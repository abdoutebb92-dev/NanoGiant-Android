#include <android/log.h>
#include <jni.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <fstream>
#include <iomanip>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#include "chat.h"
#include "common.h"
#include "ggml-cpu.h"
#include "llama.h"
#include "sampling.h"

#define TAG "NanoGiantJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN,  TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

constexpr int BATCH_SIZE = 512;
constexpr int UBATCH_SIZE = 256;
constexpr int OVERFLOW_HEADROOM = 8;

std::mutex g_engine_mutex;
llama_model * g_model = nullptr;
llama_context * g_context = nullptr;
ggml_threadpool_t g_tp_decode = nullptr;
ggml_threadpool_t g_tp_batch = nullptr;
common_batch g_batch;
common_chat_templates_ptr g_chat_templates;
common_sampler * g_sampler = nullptr;

int g_n_ctx = 2048;
std::atomic<bool> g_stop_requested{false};

std::vector<common_chat_msg> g_chat_msgs;
llama_pos g_system_prompt_pos = 0;
llama_pos g_current_pos = 0;
llama_pos g_stop_gen_pos = 0;
std::string g_cached_token_chars;
std::ostringstream g_assistant_ss;

double g_last_pp_tok_s = 0.0;
double g_last_tg_tok_s = 0.0;
int64_t g_tg_start_us = 0;
int g_tg_tokens = 0;

void android_log_callback(ggml_log_level level, const char * text, void * /*user_data*/) {
    if (!text) return;
    int prio = ANDROID_LOG_INFO;
    if (level == GGML_LOG_LEVEL_ERROR) prio = ANDROID_LOG_ERROR;
    else if (level == GGML_LOG_LEVEL_WARN) prio = ANDROID_LOG_WARN;
    else if (level == GGML_LOG_LEVEL_DEBUG) prio = ANDROID_LOG_DEBUG;
    __android_log_print(prio, "llama.cpp", "%s", text);
}

struct CpuTopology {
    int total_cores = 0;
    std::vector<int> big_cores;
    std::vector<long> max_freqs_khz;
    long top_freq_khz = 0;
};

CpuTopology detect_cpu_topology() {
    CpuTopology topo;
    int n_cpus = static_cast<int>(sysconf(_SC_NPROCESSORS_CONF));
    if (n_cpus <= 0) n_cpus = 8;
    topo.total_cores = n_cpus;
    topo.max_freqs_khz.resize(n_cpus, 0);

    for (int cpu = 0; cpu < n_cpus; ++cpu) {
        std::string path = "/sys/devices/system/cpu/cpu" + std::to_string(cpu) + "/cpufreq/cpuinfo_max_freq";
        std::ifstream f(path);
        long freq = 0;
        if (f >> freq) {
            topo.max_freqs_khz[cpu] = freq;
            if (freq > topo.top_freq_khz) {
                topo.top_freq_khz = freq;
            }
        }
    }

    if (topo.top_freq_khz > 0) {
        long threshold = static_cast<long>(topo.top_freq_khz * 0.92);
        for (int cpu = 0; cpu < n_cpus; ++cpu) {
            if (topo.max_freqs_khz[cpu] >= threshold) {
                topo.big_cores.push_back(cpu);
            }
        }
    }
    return topo;
}

void create_threadpools(
    int n_threads_decode,
    int n_threads_batch,
    bool big_core_affinity,
    ggml_threadpool_t & out_decode,
    ggml_threadpool_t & out_batch
) {
    CpuTopology topo = detect_cpu_topology();

    // Decode threadpool: pinned to Cortex-A76 big cores with polling=50 and HIGH priority
    // to eliminate inter-layer wakeup latency and schedutil frequency drops.
    struct ggml_threadpool_params tp_decode_params = ggml_threadpool_params_default(std::max(1, n_threads_decode));
    tp_decode_params.prio = GGML_SCHED_PRIO_HIGH;
    tp_decode_params.poll = 50;
    if (big_core_affinity && !topo.big_cores.empty()) {
        for (int cpu : topo.big_cores) {
            if (cpu >= 0 && cpu < GGML_MAX_N_THREADS) {
                tp_decode_params.cpumask[cpu] = true;
            }
        }
        tp_decode_params.strict_cpu = true;
        LOGI("Decode threadpool: %d thread(s) pinned to %zu big core(s) (poll=50, prio=HIGH)",
             tp_decode_params.n_threads, topo.big_cores.size());
    }

    // Batch/Prefill threadpool: uses all available cores for compute-bound prompt processing.
    struct ggml_threadpool_params tp_batch_params = ggml_threadpool_params_default(std::max(1, n_threads_batch));
    tp_batch_params.prio = GGML_SCHED_PRIO_HIGH;
    tp_batch_params.poll = 50;

    out_decode = ggml_threadpool_new(&tp_decode_params);
    out_batch = ggml_threadpool_new(&tp_batch_params);
}

bool is_valid_utf8(const char * string) {
    if (!string) return true;
    const auto * bytes = reinterpret_cast<const unsigned char *>(string);
    while (*bytes != 0x00) {
        int num = 1;
        if ((*bytes & 0x80) == 0x00) num = 1;
        else if ((*bytes & 0xE0) == 0xC0) num = 2;
        else if ((*bytes & 0xF0) == 0xE0) num = 3;
        else if ((*bytes & 0xF8) == 0xF0) num = 4;
        else return false;

        bytes += 1;
        for (int i = 1; i < num; ++i) {
            if ((*bytes & 0xC0) != 0x80) return false;
            bytes += 1;
        }
    }
    return true;
}

void reset_long_term_states(bool clear_kv = true) {
    g_chat_msgs.clear();
    g_system_prompt_pos = 0;
    g_current_pos = 0;
    if (clear_kv && g_context) {
        llama_memory_clear(llama_get_memory(g_context), false);
    }
}

void reset_short_term_states() {
    g_stop_gen_pos = 0;
    g_cached_token_chars.clear();
    g_assistant_ss.str("");
    g_assistant_ss.clear();
    g_tg_start_us = 0;
    g_tg_tokens = 0;
}

void shift_context() {
    if (!g_context) return;
    const int n_discard = std::max(1, (g_current_pos - g_system_prompt_pos) / 2);
    LOGI("Context full (%d/%d), discarding %d tokens", g_current_pos, g_n_ctx, n_discard);
    llama_memory_seq_rm(llama_get_memory(g_context), 0, g_system_prompt_pos, g_system_prompt_pos + n_discard);
    llama_memory_seq_add(llama_get_memory(g_context), 0, g_system_prompt_pos + n_discard, g_current_pos, -n_discard);
    g_current_pos -= n_discard;
}

std::string chat_add_and_format(const std::string & role, const std::string & content) {
    common_chat_msg new_msg;
    new_msg.role = role;
    new_msg.content = content;
    auto formatted = common_chat_format_single(
        g_chat_templates.get(), g_chat_msgs, new_msg, role == "user", /*use_jinja=*/false);
    g_chat_msgs.push_back(std::move(new_msg));
    return formatted;
}

int decode_tokens_in_batches(
    llama_context * ctx,
    common_batch & batch,
    const llama_tokens & tokens,
    llama_pos start_pos,
    bool compute_last_logit
) {
    for (int i = 0; i < static_cast<int>(tokens.size()); i += BATCH_SIZE) {
        if (g_stop_requested.load(std::memory_order_relaxed)) {
            return 3;
        }
        const int cur_batch_size = std::min(static_cast<int>(tokens.size()) - i, BATCH_SIZE);
        batch.clear();

        if (start_pos + i + cur_batch_size >= g_n_ctx - OVERFLOW_HEADROOM) {
            shift_context();
            start_pos = g_current_pos - i;
        }

        for (int j = 0; j < cur_batch_size; ++j) {
            const llama_token token_id = tokens[i + j];
            const llama_pos pos = start_pos + i + j;
            const bool want_logit = compute_last_logit && (i + j == static_cast<int>(tokens.size()) - 1);
            batch.add(token_id, pos, 0, want_logit);
        }

        const int rc = llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get());
        if (rc != 0) {
            LOGE("llama_process failed with %d", rc);
            return 1;
        }
    }
    return 0;
}

void free_context_locked() {
    if (g_sampler) {
        common_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    g_chat_templates.reset();
    g_batch = common_batch();
    if (g_context) {
        llama_detach_threadpool(g_context);
        llama_free(g_context);
        g_context = nullptr;
    }
    if (g_tp_decode) {
        ggml_threadpool_free(g_tp_decode);
        g_tp_decode = nullptr;
    }
    if (g_tp_batch) {
        ggml_threadpool_free(g_tp_batch);
        g_tp_batch = nullptr;
    }
}

void free_model_locked() {
    free_context_locked();
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
}

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_nanogiant_android_engine_LlamaEngine_nativeInit(JNIEnv * /*env*/, jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    llama_log_set(android_log_callback, nullptr);
    llama_backend_init();
    LOGI("NanoGiant llama.cpp backend initialized (ARMv8.2-A + dotprod + fp16 + KleidiAI + ThinLTO)");
}

JNIEXPORT jint JNICALL
Java_com_nanogiant_android_engine_LlamaEngine_nativeLoadModel(
    JNIEnv * env, jobject /*thiz*/, jstring jmodel_path
) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    free_model_locked();

    const char * path = env->GetStringUTFChars(jmodel_path, nullptr);
    if (!path) return 1;

    llama_model_params mparams = llama_model_default_params();

    LOGI("Loading GGUF model: %s", path);
    g_model = llama_model_load_from_file(path, mparams);
    env->ReleaseStringUTFChars(jmodel_path, path);

    if (!g_model) {
        LOGE("Failed to load model");
        return 2;
    }
    return 0;
}

JNIEXPORT jint JNICALL
Java_com_nanogiant_android_engine_LlamaEngine_nativePrepareContext(
    JNIEnv * /*env*/, jobject /*thiz*/,
    jint n_ctx,
    jint n_threads,
    jint n_threads_batch,
    jboolean flash_attn,
    jboolean kv_q8_0,
    jboolean big_core_affinity,
    jfloat temp,
    jint top_k,
    jfloat top_p,
    jfloat min_p
) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (!g_model) return 1;

    free_context_locked();
    reset_long_term_states(false);
    reset_short_term_states();

    g_n_ctx = std::max(512, static_cast<int>(n_ctx));

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = g_n_ctx;
    cparams.n_batch = BATCH_SIZE;
    cparams.n_ubatch = UBATCH_SIZE;
    cparams.n_threads = std::max(1, static_cast<int>(n_threads));
    cparams.n_threads_batch = std::max(1, static_cast<int>(n_threads_batch));
    cparams.flash_attn_type = (flash_attn == JNI_TRUE)
        ? LLAMA_FLASH_ATTN_TYPE_ENABLED
        : LLAMA_FLASH_ATTN_TYPE_DISABLED;

    if (kv_q8_0 == JNI_TRUE) {
        cparams.type_k = GGML_TYPE_Q8_0;
        cparams.type_v = GGML_TYPE_Q8_0;
    }

    g_context = llama_init_from_model(g_model, cparams);
    if (!g_context) {
        LOGE("llama_init_from_model failed");
        return 2;
    }

    create_threadpools(
        cparams.n_threads,
        cparams.n_threads_batch,
        big_core_affinity == JNI_TRUE,
        g_tp_decode,
        g_tp_batch
    );
    llama_attach_threadpool(g_context, g_tp_decode, g_tp_batch);

    g_batch = common_batch(g_context);
    g_chat_templates = common_chat_templates_init(g_model, "");

    common_params_sampling sparams;
    sparams.temp = temp;
    sparams.top_k = top_k;
    sparams.top_p = top_p;
    sparams.min_p = min_p;
    g_sampler = common_sampler_init(g_model, sparams);

    LOGI("Context prepared: n_ctx=%d, threads=%d/%d, flash_attn=%d, kv_q8=%d",
         g_n_ctx, cparams.n_threads, cparams.n_threads_batch,
         flash_attn == JNI_TRUE, kv_q8_0 == JNI_TRUE);
    return 0;
}

JNIEXPORT jint JNICALL
Java_com_nanogiant_android_engine_LlamaEngine_nativeProcessSystemPrompt(
    JNIEnv * env, jobject /*thiz*/, jstring jsystem_prompt
) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (!g_context || !g_model) return 1;

    g_stop_requested.store(false, std::memory_order_relaxed);
    reset_long_term_states(true);
    reset_short_term_states();

    const char * raw = env->GetStringUTFChars(jsystem_prompt, nullptr);
    std::string prompt(raw ? raw : "");
    env->ReleaseStringUTFChars(jsystem_prompt, raw);

    if (prompt.empty()) {
        return 0;
    }

    const bool has_template = common_chat_templates_was_explicit(g_chat_templates.get());
    std::string formatted = has_template ? chat_add_and_format("system", prompt) : prompt;

    const auto tokens = common_tokenize(g_context, formatted, has_template, has_template);
    if (static_cast<int>(tokens.size()) > g_n_ctx - OVERFLOW_HEADROOM) {
        return 2;
    }

    if (decode_tokens_in_batches(g_context, g_batch, tokens, g_current_pos, false) != 0) {
        return 3;
    }

    g_system_prompt_pos = g_current_pos = static_cast<llama_pos>(tokens.size());
    return 0;
}

JNIEXPORT jint JNICALL
Java_com_nanogiant_android_engine_LlamaEngine_nativeProcessUserPrompt(
    JNIEnv * env, jobject /*thiz*/, jstring juser_prompt, jint max_tokens
) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (!g_context || !g_model) return 1;

    g_stop_requested.store(false, std::memory_order_relaxed);
    reset_short_term_states();

    const char * raw = env->GetStringUTFChars(juser_prompt, nullptr);
    std::string prompt(raw ? raw : "");
    env->ReleaseStringUTFChars(juser_prompt, raw);

    const bool has_template = common_chat_templates_was_explicit(g_chat_templates.get());
    std::string formatted = has_template ? chat_add_and_format("user", prompt) : prompt;

    auto tokens = common_tokenize(g_context, formatted, has_template, has_template);
    const int max_input = g_n_ctx - OVERFLOW_HEADROOM;
    if (static_cast<int>(tokens.size()) > max_input) {
        tokens.resize(max_input);
    }

    const int64_t t_start = ggml_time_us();
    const int rc = decode_tokens_in_batches(g_context, g_batch, tokens, g_current_pos, true);
    const int64_t t_end = ggml_time_us();

    if (rc != 0) {
        return rc;
    }

    const double dt_s = std::max(1e-6, static_cast<double>(t_end - t_start) / 1e6);
    g_last_pp_tok_s = static_cast<double>(tokens.size()) / dt_s;

    g_current_pos += static_cast<llama_pos>(tokens.size());
    g_stop_gen_pos = g_current_pos + static_cast<llama_pos>(max_tokens);
    g_tg_start_us = ggml_time_us();
    g_tg_tokens = 0;
    return 0;
}

JNIEXPORT jstring JNICALL
Java_com_nanogiant_android_engine_LlamaEngine_nativeGenerateNextToken(
    JNIEnv * env, jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (!g_context || !g_model || !g_sampler) return nullptr;

    if (g_stop_requested.load(std::memory_order_relaxed)) {
        if (!g_assistant_ss.str().empty() && common_chat_templates_was_explicit(g_chat_templates.get())) {
            chat_add_and_format("assistant", g_assistant_ss.str());
        }
        return nullptr;
    }

    if (g_current_pos >= g_n_ctx - OVERFLOW_HEADROOM) {
        shift_context();
    }

    if (g_current_pos >= g_stop_gen_pos) {
        if (common_chat_templates_was_explicit(g_chat_templates.get())) {
            chat_add_and_format("assistant", g_assistant_ss.str());
        }
        return nullptr;
    }

    const llama_token new_token = common_sampler_sample(g_sampler, g_context, -1);
    common_sampler_accept(g_sampler, new_token, true);

    if (llama_vocab_is_eog(llama_model_get_vocab(g_model), new_token)) {
        if (common_chat_templates_was_explicit(g_chat_templates.get())) {
            chat_add_and_format("assistant", g_assistant_ss.str());
        }
        return nullptr;
    }

    g_batch.clear();
    g_batch.add(new_token, g_current_pos, 0, true);
    if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) != 0) {
        return nullptr;
    }

    g_current_pos++;
    g_tg_tokens++;
    const double dt_s = std::max(1e-6, static_cast<double>(ggml_time_us() - g_tg_start_us) / 1e6);
    g_last_tg_tok_s = static_cast<double>(g_tg_tokens) / dt_s;

    std::string piece = common_token_to_piece(g_context, new_token);
    g_cached_token_chars += piece;

    if (is_valid_utf8(g_cached_token_chars.c_str())) {
        jstring res = env->NewStringUTF(g_cached_token_chars.c_str());
        g_assistant_ss << g_cached_token_chars;
        g_cached_token_chars.clear();
        return res;
    }
    return env->NewStringUTF("");
}

JNIEXPORT void JNICALL
Java_com_nanogiant_android_engine_LlamaEngine_nativeStopGeneration(JNIEnv * /*env*/, jobject /*thiz*/) {
    g_stop_requested.store(true, std::memory_order_relaxed);
}

JNIEXPORT jdoubleArray JNICALL
Java_com_nanogiant_android_engine_LlamaEngine_nativeGetLastStats(JNIEnv * env, jobject /*thiz*/) {
    jdoubleArray arr = env->NewDoubleArray(3);
    jdouble vals[3] = {
        g_last_pp_tok_s,
        g_last_tg_tok_s,
        static_cast<jdouble>(g_tg_tokens)
    };
    env->SetDoubleArrayRegion(arr, 0, 3, vals);
    return arr;
}

JNIEXPORT jstring JNICALL
Java_com_nanogiant_android_engine_LlamaEngine_nativeBenchModel(
    JNIEnv * env, jobject /*thiz*/, jint pp, jint tg, jint n_threads, jint n_threads_batch, jboolean big_core_affinity
) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (!g_model) {
        return env->NewStringUTF("Model not loaded.");
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = std::max(512, static_cast<int>(pp) + static_cast<int>(tg) + 16);
    cparams.n_batch = BATCH_SIZE;
    cparams.n_ubatch = UBATCH_SIZE;
    cparams.n_threads = std::max(1, static_cast<int>(n_threads));
    cparams.n_threads_batch = std::max(1, static_cast<int>(n_threads_batch));
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_ENABLED;
    cparams.type_k = GGML_TYPE_Q8_0;
    cparams.type_v = GGML_TYPE_Q8_0;

    llama_context * ctx = llama_init_from_model(g_model, cparams);
    if (!ctx) {
        return env->NewStringUTF("Failed to create benchmark context.");
    }

    ggml_threadpool_t tp_dec = nullptr;
    ggml_threadpool_t tp_bat = nullptr;
    create_threadpools(cparams.n_threads, cparams.n_threads_batch, big_core_affinity == JNI_TRUE, tp_dec, tp_bat);
    llama_attach_threadpool(ctx, tp_dec, tp_bat);

    common_batch batch(ctx);
    for (int i = 0; i < pp; ++i) {
        batch.add(0, i, 0, false);
    }
    batch.set_output(batch.size() - 1, true);
    llama_memory_clear(llama_get_memory(ctx), false);

    const int64_t t_pp0 = ggml_time_us();
    llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get());
    const int64_t t_pp1 = ggml_time_us();

    llama_memory_clear(llama_get_memory(ctx), false);
    const int64_t t_tg0 = ggml_time_us();
    for (int i = 0; i < tg; ++i) {
        batch.clear();
        batch.add(0, i, 0, true);
        llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get());
    }
    const int64_t t_tg1 = ggml_time_us();

    llama_detach_threadpool(ctx);
    llama_free(ctx);
    ggml_threadpool_free(tp_dec);
    ggml_threadpool_free(tp_bat);

    const double pp_tps = static_cast<double>(pp) / std::max(1e-6, (t_pp1 - t_pp0) / 1e6);
    const double tg_tps = static_cast<double>(tg) / std::max(1e-6, (t_tg1 - t_tg0) / 1e6);

    char desc[128];
    llama_model_desc(g_model, desc, sizeof(desc));

    std::ostringstream ss;
    ss << std::fixed << std::setprecision(2);
    ss << "Model: " << desc << "\n"
       << "Threads: decode=" << cparams.n_threads << " (A76), batch=" << cparams.n_threads_batch
       << " | Poll=50 | Big-Core: " << (big_core_affinity ? "ON" : "OFF") << "\n"
       << "Prompt Processing (pp" << pp << "): " << pp_tps << " tok/s\n"
       << "Token Generation (tg" << tg << "): " << tg_tps << " tok/s";
    return env->NewStringUTF(ss.str().c_str());
}

JNIEXPORT jstring JNICALL
Java_com_nanogiant_android_engine_LlamaEngine_nativeGetHardwareInfo(JNIEnv * env, jobject /*thiz*/) {
    CpuTopology topo = detect_cpu_topology();
    std::ostringstream ss;
    ss << "Cores: " << topo.total_cores
       << " | Big cores: " << topo.big_cores.size();
    if (topo.top_freq_khz > 0) {
        ss << " (" << (topo.top_freq_khz / 1000) << " MHz)";
    }
    ss << "\nISA: ARMv8.2-A + dotprod + fp16 + KleidiAI + ThinLTO";
    return env->NewStringUTF(ss.str().c_str());
}

JNIEXPORT void JNICALL
Java_com_nanogiant_android_engine_LlamaEngine_nativeUnload(JNIEnv * /*env*/, jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    reset_long_term_states(false);
    reset_short_term_states();
    free_model_locked();
}

} // extern "C"

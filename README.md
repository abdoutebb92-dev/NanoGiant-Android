# NanoGiant-Android

An on-device AI Android application and CLI toolchain built around [llama.cpp](https://github.com/ggml-org/llama.cpp), tuned for **MediaTek Helio G200** (and compatible ARMv8.2-A Android devices).

## Helio G200 Optimizations

The MediaTek Helio G200 features **2× ARM Cortex-A76 @ 2.2 GHz + 6× ARM Cortex-A55 @ 2.0 GHz** (`ARMv8.2-A`) and **LPDDR4X** memory (`~17 GB/s` bandwidth). NanoGiant applies:

- **ISA & Kernels**: Compiled with `-march=armv8.2-a+dotprod+fp16` and **ARM KleidiAI** (`GGML_CPU_KLEIDIAI=ON`) statically linked (`BUILD_SHARED_LIBS=OFF`) for zero-dlopen overhead.
- **Big-Core Affinity (`sched_setaffinity`)**: Automatically detects the Cortex-A76 big cores via `/sys/devices/system/cpu/cpu*/cpufreq/cpuinfo_max_freq` and pins decode threads (`n_threads = 2`) to them, avoiding Cortex-A55 barrier stalls on memory-bound token generation.
- **Memory Bandwidth Reduction**: Enables **Q8_0 KV cache** (`type_k = Q8_0`, `type_v = Q8_0`) and **Flash Attention** (`LLAMA_FLASH_ATTN_TYPE_ENABLED`) to cut LPDDR4X traffic.
- **Separate Prefill & Decode Threading**: Uses `n_threads = 2` for token decode and `n_threads_batch = 4` for prompt processing with `n_ubatch = 256` to fit L2/L3 cache.
- **Recommended Models**: `Q4_0` (triggers KleidiAI `dotprod` kernels) or `Q4_K_M` 1B–3B GGUF models (e.g., Qwen2.5-1.5B, Llama-3.2-1B, Gemma-3-1B).

## Repository Layout

- `app/`: Jetpack Compose Android app (`com.nanogiant.android`) + JNI C++ engine (`app/src/main/cpp/nanogiant_jni.cpp`) + task router (`TaskRouter.kt`).
- `scripts/build-android-ndk.sh`: cross-compile `llama-cli` for Android ARM64 using the NDK.
- `scripts/build-termux.sh`: native build inside Termux on an ARM64 Android device.
- `.github/workflows/android-build.yml`: builds both the downloadable Android APK and the `llama-cli` binary.
- `nanogiant/router.py`: Python task router prototype.

## Build the Android APK

1. Clone `llama.cpp` into `third_party/llama.cpp`:
   ```bash
   mkdir -p third_party
   git clone --depth 1 https://github.com/ggml-org/llama.cpp third_party/llama.cpp
   ```
2. Build the APK with Gradle:
   ```bash
   ./gradlew assembleDebug
   # or for release:
   ./gradlew assembleRelease
   ```
   Output APK: `app/build/outputs/apk/debug/app-debug.apk` (or `release/app-release.apk`).

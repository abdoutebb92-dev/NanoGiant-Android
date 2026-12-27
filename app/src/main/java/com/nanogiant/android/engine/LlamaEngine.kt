package com.nanogiant.android.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

enum class PerformancePreset(
    val label: String,
    val subtitle: String,
    val decodeThreads: Int,
    val batchThreads: Int,
    val contextSize: Int,
    val flashAttn: Boolean,
    val kvQ8: Boolean,
    val bigCoreAffinity: Boolean
) {
    HELIO_G200_TURBO(
        label = "Helio G200 Turbo",
        subtitle = "2 Big Cores (A76) Decode • 6-Thread Prefill • Poll=50",
        decodeThreads = 2,
        batchThreads = 6,
        contextSize = 2048,
        flashAttn = true,
        kvQ8 = true,
        bigCoreAffinity = true
    ),
    BALANCED(
        label = "Balanced (4 Threads)",
        subtitle = "2×A76 + 2×A55 • Good prefill speed",
        decodeThreads = 4,
        batchThreads = 6,
        contextSize = 2048,
        flashAttn = true,
        kvQ8 = true,
        bigCoreAffinity = false
    ),
    LONG_CONTEXT(
        label = "Long Context (4K)",
        subtitle = "2 Big Cores • 4096 ctx • Q8 KV",
        decodeThreads = 2,
        batchThreads = 6,
        contextSize = 4096,
        flashAttn = true,
        kvQ8 = true,
        bigCoreAffinity = true
    )
}

data class EngineConfig(
    val decodeThreads: Int = PerformancePreset.HELIO_G200_TURBO.decodeThreads,
    val batchThreads: Int = PerformancePreset.HELIO_G200_TURBO.batchThreads,
    val contextSize: Int = PerformancePreset.HELIO_G200_TURBO.contextSize,
    val flashAttn: Boolean = PerformancePreset.HELIO_G200_TURBO.flashAttn,
    val kvQ8: Boolean = PerformancePreset.HELIO_G200_TURBO.kvQ8,
    val bigCoreAffinity: Boolean = PerformancePreset.HELIO_G200_TURBO.bigCoreAffinity,
    val disableThinking: Boolean = true,
    val temperature: Float = 0.6f,
    val topK: Int = 40,
    val topP: Float = 0.9f,
    val minP: Float = 0.05f,
    val maxTokens: Int = 512
)

data class InferenceStats(
    val ppTokPerSec: Double = 0.0,
    val tgTokPerSec: Double = 0.0,
    val generatedTokens: Int = 0
)

sealed class TokenEvent {
    data class Token(val text: String, val stats: InferenceStats) : TokenEvent()
    data class Done(val stats: InferenceStats) : TokenEvent()
    data class Error(val message: String) : TokenEvent()
}

class LlamaEngine {
    companion object {
        init {
            System.loadLibrary("nanogiant")
        }
    }

    private val inferenceDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "NanoGiant-Inference").apply {
            priority = Thread.MAX_PRIORITY
        }
    }.asCoroutineDispatcher()

    @Volatile
    private var initialized = false

    @Volatile
    private var modelLoaded = false

    @Volatile
    private var contextPrepared = false

    private external fun nativeInit()
    private external fun nativeLoadModel(modelPath: String): Int
    private external fun nativePrepareContext(
        nCtx: Int,
        nThreads: Int,
        nThreadsBatch: Int,
        flashAttn: Boolean,
        kvQ8: Boolean,
        bigCoreAffinity: Boolean,
        temp: Float,
        topK: Int,
        topP: Float,
        minP: Float
    ): Int
    private external fun nativeProcessSystemPrompt(systemPrompt: String): Int
    private external fun nativeProcessUserPrompt(userPrompt: String, maxTokens: Int): Int
    private external fun nativeGenerateNextToken(): String?
    private external fun nativeStopGeneration()
    private external fun nativeGetLastStats(): DoubleArray
    private external fun nativeBenchModel(
        pp: Int,
        tg: Int,
        nThreads: Int,
        nThreadsBatch: Int,
        bigCoreAffinity: Boolean
    ): String
    private external fun nativeGetHardwareInfo(): String
    private external fun nativeUnload()

    suspend fun initIfNeeded() = withContext(inferenceDispatcher) {
        if (!initialized) {
            nativeInit()
            initialized = true
        }
    }

    suspend fun getHardwareInfo(): String = withContext(Dispatchers.IO) {
        nativeGetHardwareInfo()
    }

    suspend fun loadModel(path: String, config: EngineConfig): Result<Unit> = withContext(inferenceDispatcher) {
        if (!initialized) {
            nativeInit()
            initialized = true
        }
        contextPrepared = false
        modelLoaded = false

        val loadRc = nativeLoadModel(path)
        if (loadRc != 0) {
            return@withContext Result.failure(IllegalStateException("Failed to load GGUF model (code $loadRc)"))
        }
        modelLoaded = true

        val prepRc = nativePrepareContext(
            nCtx = config.contextSize,
            nThreads = config.decodeThreads,
            nThreadsBatch = config.batchThreads,
            flashAttn = config.flashAttn,
            kvQ8 = config.kvQ8,
            bigCoreAffinity = config.bigCoreAffinity,
            temp = config.temperature,
            topK = config.topK,
            topP = config.topP,
            minP = config.minP
        )
        if (prepRc != 0) {
            return@withContext Result.failure(IllegalStateException("Failed to prepare inference context (code $prepRc)"))
        }
        contextPrepared = true
        Result.success(Unit)
    }

    suspend fun applyConfig(config: EngineConfig): Result<Unit> = withContext(inferenceDispatcher) {
        if (!modelLoaded) return@withContext Result.success(Unit)
        val prepRc = nativePrepareContext(
            nCtx = config.contextSize,
            nThreads = config.decodeThreads,
            nThreadsBatch = config.batchThreads,
            flashAttn = config.flashAttn,
            kvQ8 = config.kvQ8,
            bigCoreAffinity = config.bigCoreAffinity,
            temp = config.temperature,
            topK = config.topK,
            topP = config.topP,
            minP = config.minP
        )
        if (prepRc != 0) {
            contextPrepared = false
            Result.failure(IllegalStateException("Failed to apply config (code $prepRc)"))
        } else {
            contextPrepared = true
            Result.success(Unit)
        }
    }

    suspend fun setSystemPrompt(systemPrompt: String): Result<Unit> = withContext(inferenceDispatcher) {
        if (!contextPrepared) return@withContext Result.failure(IllegalStateException("Model not ready"))
        val rc = nativeProcessSystemPrompt(systemPrompt)
        if (rc != 0) {
            Result.failure(IllegalStateException("System prompt failed (code $rc)"))
        } else {
            Result.success(Unit)
        }
    }

    fun generateResponse(userPrompt: String, maxTokens: Int): Flow<TokenEvent> = flow {
        if (!contextPrepared) {
            emit(TokenEvent.Error("Model is not loaded."))
            return@flow
        }

        val rc = nativeProcessUserPrompt(userPrompt, maxTokens)
        if (rc != 0) {
            emit(TokenEvent.Error("Prompt evaluation failed (code $rc)"))
            return@flow
        }

        while (true) {
            val piece = nativeGenerateNextToken() ?: break
            val rawStats = nativeGetLastStats()
            val stats = InferenceStats(
                ppTokPerSec = rawStats.getOrElse(0) { 0.0 },
                tgTokPerSec = rawStats.getOrElse(1) { 0.0 },
                generatedTokens = rawStats.getOrElse(2) { 0.0 }.toInt()
            )
            if (piece.isNotEmpty()) {
                emit(TokenEvent.Token(piece, stats))
            }
        }

        val finalRaw = nativeGetLastStats()
        emit(
            TokenEvent.Done(
                InferenceStats(
                    ppTokPerSec = finalRaw.getOrElse(0) { 0.0 },
                    tgTokPerSec = finalRaw.getOrElse(1) { 0.0 },
                    generatedTokens = finalRaw.getOrElse(2) { 0.0 }.toInt()
                )
            )
        )
    }.flowOn(inferenceDispatcher)

    fun stopGeneration() {
        nativeStopGeneration()
    }

    suspend fun runBenchmark(config: EngineConfig): String = withContext(inferenceDispatcher) {
        if (!modelLoaded) return@withContext "Load a GGUF model first to benchmark."
        nativeBenchModel(
            pp = 128,
            tg = 64,
            nThreads = config.decodeThreads,
            nThreadsBatch = config.batchThreads,
            bigCoreAffinity = config.bigCoreAffinity
        )
    }

    suspend fun unload() = withContext(inferenceDispatcher) {
        contextPrepared = false
        modelLoaded = false
        nativeUnload()
    }
}

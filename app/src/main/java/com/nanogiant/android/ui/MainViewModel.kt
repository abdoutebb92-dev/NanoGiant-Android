package com.nanogiant.android.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nanogiant.android.engine.EngineConfig
import com.nanogiant.android.engine.InferenceStats
import com.nanogiant.android.engine.LlamaEngine
import com.nanogiant.android.engine.PerformancePreset
import com.nanogiant.android.engine.TokenEvent
import com.nanogiant.android.router.TaskRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class ChatMessage(
    val id: Long,
    val isUser: Boolean,
    val text: String,
    val expertTag: String? = null,
    val speedTokPerSec: Double? = null
)

data class MainUiState(
    val messages: List<ChatMessage> = emptyList(),
    val availableModels: List<File> = emptyList(),
    val activeModel: File? = null,
    val isLoadingModel: Boolean = false,
    val loadingStatus: String? = null,
    val isGenerating: Boolean = false,
    val isBenchmarking: Boolean = false,
    val benchmarkResult: String? = null,
    val hardwareInfo: String = "Detecting ARM64 CPU...",
    val stats: InferenceStats = InferenceStats(),
    val selectedPreset: PerformancePreset = PerformancePreset.HELIO_G200_TURBO,
    val config: EngineConfig = EngineConfig(),
    val errorMessage: String? = null,
    val activeSystemExpert: TaskRouter.Expert = TaskRouter.Expert.GENERAL
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val engine = LlamaEngine()
    private val modelsDir: File = File(application.filesDir, "models").apply { mkdirs() }

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var generationJob: Job? = null
    private var nextMessageId = 1L
    private var currentSystemPromptSent = false

    init {
        viewModelScope.launch {
            engine.initIfNeeded()
            val hw = engine.getHardwareInfo()
            val models = scanModels()
            _uiState.update {
                it.copy(
                    hardwareInfo = hw,
                    availableModels = models
                )
            }
        }
    }

    private fun scanModels(): List<File> {
        return modelsDir.listFiles { file ->
            file.isFile && file.name.endsWith(".gguf", ignoreCase = true)
        }?.sortedBy { it.name } ?: emptyList()
    }

    fun importAndLoadModel(uri: Uri) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingModel = true,
                    loadingStatus = "Importing GGUF model...",
                    errorMessage = null
                )
            }

            val importedFile = withContext(Dispatchers.IO) {
                copyUriToModelsDir(uri)
            }

            if (importedFile == null) {
                _uiState.update {
                    it.copy(
                        isLoadingModel = false,
                        loadingStatus = null,
                        errorMessage = "Could not read selected GGUF file."
                    )
                }
                return@launch
            }

            _uiState.update { it.copy(availableModels = scanModels()) }
            loadModelFile(importedFile)
        }
    }

    fun loadModelFile(file: File) {
        viewModelScope.launch {
            val cfg = _uiState.value.config
            _uiState.update {
                it.copy(
                    isLoadingModel = true,
                    loadingStatus = "Loading ${file.name}...",
                    errorMessage = null
                )
            }

            val res = engine.loadModel(file.absolutePath, cfg)
            if (res.isSuccess) {
                currentSystemPromptSent = false
                _uiState.update {
                    it.copy(
                        activeModel = file,
                        isLoadingModel = false,
                        loadingStatus = null,
                        messages = emptyList(),
                        stats = InferenceStats()
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isLoadingModel = false,
                        loadingStatus = null,
                        errorMessage = res.exceptionOrNull()?.message ?: "Failed to load model"
                    )
                }
            }
        }
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty() || _uiState.value.isGenerating || _uiState.value.activeModel == null) return

        val route = TaskRouter.classify(text)
        val userMsg = ChatMessage(
            id = nextMessageId++,
            isUser = true,
            text = text,
            expertTag = route.expert.label
        )
        val assistantMsgId = nextMessageId++
        val assistantPlaceholder = ChatMessage(
            id = assistantMsgId,
            isUser = false,
            text = "",
            expertTag = route.expert.label
        )

        _uiState.update {
            it.copy(
                messages = it.messages + userMsg + assistantPlaceholder,
                isGenerating = true,
                errorMessage = null,
                activeSystemExpert = route.expert
            )
        }

        generationJob = viewModelScope.launch {
            if (!currentSystemPromptSent) {
                engine.setSystemPrompt(route.expert.systemPrompt)
                currentSystemPromptSent = true
            }

            val promptForEngine = if (_uiState.value.config.disableThinking) {
                "$text /no_think"
            } else {
                text
            }

            val buffer = StringBuilder()
            var lastUiEmitMs = 0L
            engine.generateResponse(promptForEngine, _uiState.value.config.maxTokens).collect { event ->
                when (event) {
                    is TokenEvent.Token -> {
                        buffer.append(event.text)
                        val nowMs = android.os.SystemClock.elapsedRealtime()
                        if (nowMs - lastUiEmitMs >= 50L) {
                            lastUiEmitMs = nowMs
                            val currentText = buffer.toString()
                            _uiState.update { state ->
                                state.copy(
                                    stats = event.stats,
                                    messages = state.messages.map { msg ->
                                        if (msg.id == assistantMsgId) {
                                            msg.copy(
                                                text = currentText,
                                                speedTokPerSec = event.stats.tgTokPerSec
                                            )
                                        } else msg
                                    }
                                )
                            }
                        }
                    }
                    is TokenEvent.Done -> {
                        _uiState.update { state ->
                            state.copy(
                                isGenerating = false,
                                stats = event.stats,
                                messages = state.messages.map { msg ->
                                    if (msg.id == assistantMsgId) {
                                        msg.copy(
                                            text = buffer.toString().ifEmpty { "(No output)" },
                                            speedTokPerSec = event.stats.tgTokPerSec
                                        )
                                    } else msg
                                }
                            )
                        }
                    }
                    is TokenEvent.Error -> {
                        _uiState.update {
                            it.copy(
                                isGenerating = false,
                                errorMessage = event.message
                            )
                        }
                    }
                }
            }
        }
    }

    fun stopGeneration() {
        engine.stopGeneration()
    }

    fun clearChat() {
        if (_uiState.value.isGenerating) return
        viewModelScope.launch {
            currentSystemPromptSent = false
            engine.applyConfig(_uiState.value.config)
            _uiState.update {
                it.copy(messages = emptyList(), stats = InferenceStats())
            }
        }
    }

    fun selectPreset(preset: PerformancePreset) {
        val newConfig = _uiState.value.config.copy(
            decodeThreads = preset.decodeThreads,
            batchThreads = preset.batchThreads,
            contextSize = preset.contextSize,
            flashAttn = preset.flashAttn,
            kvQ8 = preset.kvQ8,
            bigCoreAffinity = preset.bigCoreAffinity
        )
        _uiState.update { it.copy(selectedPreset = preset, config = newConfig) }
        reapplyConfig(newConfig)
    }

    fun updateConfig(newConfig: EngineConfig) {
        _uiState.update { it.copy(config = newConfig) }
        reapplyConfig(newConfig)
    }

    private fun reapplyConfig(cfg: EngineConfig) {
        if (_uiState.value.activeModel == null || _uiState.value.isGenerating) return
        viewModelScope.launch {
            currentSystemPromptSent = false
            engine.applyConfig(cfg)
            _uiState.update { it.copy(messages = emptyList(), stats = InferenceStats()) }
        }
    }

    fun runBenchmark() {
        if (_uiState.value.isBenchmarking || _uiState.value.isGenerating) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBenchmarking = true, benchmarkResult = null) }
            val result = engine.runBenchmark(_uiState.value.config)
            _uiState.update { it.copy(isBenchmarking = false, benchmarkResult = result) }
        }
    }

    fun dismissBenchmark() {
        _uiState.update { it.copy(benchmarkResult = null) }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun copyUriToModelsDir(uri: Uri): File? {
        val resolver = getApplication<Application>().contentResolver
        var fileName = "model.gguf"
        var expectedSize = -1L

        resolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) fileName = cursor.getString(nameIdx) ?: fileName
                if (sizeIdx >= 0) expectedSize = cursor.getLong(sizeIdx)
            }
        }

        if (!fileName.endsWith(".gguf", ignoreCase = true)) {
            fileName = "$fileName.gguf"
        }

        val targetFile = File(modelsDir, fileName)
        if (targetFile.exists() && expectedSize > 0 && targetFile.length() == expectedSize) {
            return targetFile
        }

        return try {
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(targetFile).use { output ->
                    val buf = ByteArray(1024 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                    }
                }
            }
            targetFile
        } catch (e: Exception) {
            targetFile.delete()
            null
        }
    }

    override fun onCleared() {
        super.onCleared()
        generationJob?.cancel()
        viewModelScope.launch { engine.unload() }
    }
}

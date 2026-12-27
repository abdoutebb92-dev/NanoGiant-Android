package com.nanogiant.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nanogiant.android.ui.MainScreen
import com.nanogiant.android.ui.MainViewModel
import com.nanogiant.android.ui.NanoGiantTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NanoGiantTheme {
                val vm: MainViewModel = viewModel()
                val state by vm.uiState.collectAsState()

                val filePicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        vm.importAndLoadModel(uri)
                    }
                }

                MainScreen(
                    state = state,
                    onPickModel = { filePicker.launch(arrayOf("*/*")) },
                    onSelectModel = { vm.loadModelFile(it) },
                    onSendMessage = { vm.sendMessage(it) },
                    onStopGeneration = { vm.stopGeneration() },
                    onClearChat = { vm.clearChat() },
                    onSelectPreset = { vm.selectPreset(it) },
                    onUpdateThreads = { decode, batch ->
                        vm.updateConfig(
                            state.config.copy(decodeThreads = decode, batchThreads = batch)
                        )
                    },
                    onUpdateFlags = { bigCore, kvQ8, flashAttn ->
                        vm.updateConfig(
                            state.config.copy(
                                bigCoreAffinity = bigCore,
                                kvQ8 = kvQ8,
                                flashAttn = flashAttn
                            )
                        )
                    },
                    onToggleDisableThinking = { disable ->
                        vm.updateConfig(state.config.copy(disableThinking = disable))
                    },
                    onRunBenchmark = { vm.runBenchmark() },
                    onDismissBenchmark = { vm.dismissBenchmark() },
                    onDismissError = { vm.dismissError() }
                )
            }
        }
    }
}

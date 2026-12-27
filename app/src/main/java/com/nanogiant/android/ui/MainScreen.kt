package com.nanogiant.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanogiant.android.engine.PerformancePreset
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    state: MainUiState,
    onPickModel: () -> Unit,
    onSelectModel: (File) -> Unit,
    onSendMessage: (String) -> Unit,
    onStopGeneration: () -> Unit,
    onClearChat: () -> Unit,
    onSelectPreset: (PerformancePreset) -> Unit,
    onUpdateThreads: (decode: Int, batch: Int) -> Unit,
    onUpdateFlags: (bigCore: Boolean, kvQ8: Boolean, flashAttn: Boolean) -> Unit,
    onToggleDisableThinking: (Boolean) -> Unit,
    onRunBenchmark: () -> Unit,
    onDismissBenchmark: () -> Unit,
    onDismissError: () -> Unit
) {
    var inputText by remember { mutableStateOf("") }
    var showTuningSheet by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(state.messages.size, state.messages.lastOrNull()?.text?.length) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = state.activeModel?.name ?: "NanoGiant AI",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        val subtitle = if (state.stats.tgTokPerSec > 0) {
                            String.format(
                                Locale.US,
                                "%.1f tok/s • %s",
                                state.stats.tgTokPerSec,
                                state.selectedPreset.label
                            )
                        } else {
                            state.selectedPreset.label
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                actions = {
                    if (state.activeModel != null) {
                        IconButton(onClick = onClearChat, enabled = !state.isGenerating) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Clear chat")
                        }
                    }
                    IconButton(onClick = onPickModel, enabled = !state.isLoadingModel && !state.isGenerating) {
                        Icon(Icons.Default.FolderOpen, contentDescription = "Open GGUF model")
                    }
                    IconButton(onClick = { showTuningSheet = true }) {
                        Icon(Icons.Default.Tune, contentDescription = "Helio G200 Tuning")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
        ) {
            if (state.isLoadingModel) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(state.loadingStatus ?: "Loading...")
                    }
                }
            } else if (state.activeModel == null) {
                ModelSetupView(
                    state = state,
                    onPickModel = onPickModel,
                    onSelectModel = onSelectModel,
                    onOpenTuning = { showTuningSheet = true }
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (state.messages.isEmpty()) {
                        item {
                            ReadyBanner(state = state, onRunBenchmark = onRunBenchmark)
                        }
                    }
                    items(state.messages, key = { it.id }) { msg ->
                        ChatBubble(message = msg)
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("اكتب رسالتك هنا أو اسأل بالذكاء الاصطناعي...") },
                        maxLines = 4,
                        enabled = !state.isGenerating
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    if (state.isGenerating) {
                        IconButton(
                            onClick = onStopGeneration,
                            modifier = Modifier
                                .size(48.dp)
                                .background(
                                    MaterialTheme.colorScheme.errorContainer,
                                    RoundedCornerShape(14.dp)
                                )
                        ) {
                            Icon(
                                Icons.Default.Stop,
                                contentDescription = "Stop",
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    } else {
                        IconButton(
                            onClick = {
                                val prompt = inputText
                                inputText = ""
                                onSendMessage(prompt)
                            },
                            enabled = inputText.isNotBlank(),
                            modifier = Modifier
                                .size(48.dp)
                                .background(
                                    if (inputText.isNotBlank()) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceVariant,
                                    RoundedCornerShape(14.dp)
                                )
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send",
                                tint = if (inputText.isNotBlank()) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    if (showTuningSheet) {
        ModalBottomSheet(onDismissRequest = { showTuningSheet = false }) {
            HelioTuningSheet(
                state = state,
                onSelectPreset = onSelectPreset,
                onUpdateThreads = onUpdateThreads,
                onUpdateFlags = onUpdateFlags,
                onToggleDisableThinking = onToggleDisableThinking,
                onRunBenchmark = {
                    showTuningSheet = false
                    onRunBenchmark()
                }
            )
        }
    }

    if (state.isBenchmarking || state.benchmarkResult != null) {
        AlertDialog(
            onDismissRequest = { if (!state.isBenchmarking) onDismissBenchmark() },
            title = { Text("Helio G200 Speed Benchmark") },
            text = {
                if (state.isBenchmarking) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        Spacer(modifier = Modifier.width(12.dp))
                        Text("Measuring prompt & decode speed...")
                    }
                } else {
                    Text(
                        text = state.benchmarkResult ?: "",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                if (!state.isBenchmarking) {
                    TextButton(onClick = onDismissBenchmark) {
                        Text("OK")
                    }
                }
            }
        )
    }

    if (state.errorMessage != null) {
        AlertDialog(
            onDismissRequest = onDismissError,
            title = { Text("Error") },
            text = { Text(state.errorMessage) },
            confirmButton = {
                TextButton(onClick = onDismissError) {
                    Text("OK")
                }
            }
        )
    }
}

@Composable
private fun ModelSetupView(
    state: MainUiState,
    onPickModel: () -> Unit,
    onSelectModel: (File) -> Unit,
    onOpenTuning: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer
            )
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Memory,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Helio G200 Optimized Engine",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = state.hardwareInfo,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "أفضل النماذج سرعة على Helio G200: نماذج 1B–3B بصيغة Q4_0 (تستفيد مباشرة من ARM KleidiAI) أو Q4_K_M مثل Qwen2.5-1.5B و Llama-3.2-1B و Gemma-3-1B.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }

        Button(
            onClick = onPickModel,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.FolderOpen, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("اختر ملف نموذج (.gguf)")
        }

        OutlinedButton(
            onClick = onOpenTuning,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Tune, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("إعدادات الأداء (Helio G200 Turbo)")
        }

        if (state.availableModels.isNotEmpty()) {
            Text(
                text = "النماذج المحفوظة",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            state.availableModels.forEach { file ->
                val sizeMb = file.length() / (1024 * 1024)
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectModel(file) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(file.name, fontWeight = FontWeight.Medium)
                            Text(
                                text = "$sizeMb MB",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "تشغيل",
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadyBanner(state: MainUiState, onRunBenchmark: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "جاهز للعمل • ${state.selectedPreset.label}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Threads: ${state.config.decodeThreads} decode / ${state.config.batchThreads} batch • Big-Core Affinity: ${if (state.config.bigCoreAffinity) "ON" else "OFF"} • Q8 KV: ${if (state.config.kvQ8) "ON" else "OFF"}",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(modifier = Modifier.height(8.dp))
            AssistChip(
                onClick = onRunBenchmark,
                label = { Text("قياس السرعة (Benchmark)") },
                leadingIcon = {
                    Icon(
                        Icons.Default.Speed,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            )
        }
    }
}

@Composable
private fun ChatBubble(message: ChatMessage) {
    val alignment = if (message.isUser) Alignment.CenterEnd else Alignment.CenterStart
    val bgColor = if (message.isUser) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val textColor = if (message.isUser) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = alignment
    ) {
        Surface(
            color = bgColor,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                if (!message.isUser && message.expertTag != null) {
                    val speedStr = message.speedTokPerSec?.let {
                        String.format(Locale.US, " • %.1f tok/s", it)
                    } ?: ""
                    Text(
                        text = "${message.expertTag}$speedStr",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }
                Text(
                    text = message.text.ifEmpty { "..." },
                    color = textColor,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
private fun HelioTuningSheet(
    state: MainUiState,
    onSelectPreset: (PerformancePreset) -> Unit,
    onUpdateThreads: (decode: Int, batch: Int) -> Unit,
    onUpdateFlags: (bigCore: Boolean, kvQ8: Boolean, flashAttn: Boolean) -> Unit,
    onToggleDisableThinking: (Boolean) -> Unit,
    onRunBenchmark: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "إعدادات التسريع (MediaTek Helio G200)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = state.hardwareInfo,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PerformancePreset.entries.forEach { preset ->
                FilterChip(
                    selected = state.selectedPreset == preset,
                    onClick = { onSelectPreset(preset) },
                    label = {
                        Column {
                            Text(preset.label, fontWeight = FontWeight.SemiBold)
                            Text(preset.subtitle, style = MaterialTheme.typography.labelSmall)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        HorizontalDivider()

        Text(
            text = "Decode Threads: ${state.config.decodeThreads} (الموصى به لـ Helio G200: 2)",
            style = MaterialTheme.typography.bodyMedium
        )
        Slider(
            value = state.config.decodeThreads.toFloat(),
            onValueChange = { onUpdateThreads(it.roundToInt(), state.config.batchThreads) },
            valueRange = 1f..8f,
            steps = 6
        )

        Text(
            text = "Prompt Batch Threads: ${state.config.batchThreads}",
            style = MaterialTheme.typography.bodyMedium
        )
        Slider(
            value = state.config.batchThreads.toFloat(),
            onValueChange = { onUpdateThreads(state.config.decodeThreads, it.roundToInt()) },
            valueRange = 1f..8f,
            steps = 6
        )

        ToggleRow(
            title = "Big-Core Affinity (2× Cortex-A76)",
            subtitle = "تثبيت المعالجة على الأنوية القوية لمنع تباطؤ A55",
            checked = state.config.bigCoreAffinity,
            onCheckedChange = {
                onUpdateFlags(it, state.config.kvQ8, state.config.flashAttn)
            }
        )

        ToggleRow(
            title = "Q8_0 KV Cache",
            subtitle = "تقليل استهلاك باندويث الذاكرة LPDDR4X للنصف",
            checked = state.config.kvQ8,
            onCheckedChange = {
                onUpdateFlags(state.config.bigCoreAffinity, it, state.config.flashAttn)
            }
        )

        ToggleRow(
            title = "Flash Attention",
            subtitle = "تسريع الانتباه وتقليل استهلاك الذاكرة",
            checked = state.config.flashAttn,
            onCheckedChange = {
                onUpdateFlags(state.config.bigCoreAffinity, state.config.kvQ8, it)
            }
        )

        ToggleRow(
            title = "إجابة سريعة (تعطيل <think>)",
            subtitle = "إضافة /no_think لتسريع الرد في نماذج Qwen3",
            checked = state.config.disableThinking,
            onCheckedChange = onToggleDisableThinking
        )

        if (state.activeModel != null) {
            Button(
                onClick = onRunBenchmark,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Speed, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("تشغيل اختبار السرعة (Benchmark)")
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

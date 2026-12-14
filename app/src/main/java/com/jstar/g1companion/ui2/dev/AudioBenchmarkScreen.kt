package com.jstar.g1companion.ui2.dev

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jstar.g1companion.audio.AudioBenchmarkRunner
import com.jstar.g1companion.audio.BenchmarkMode
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.screens.G1SingleSelectScreen
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type
import java.util.Locale

private enum class LabPicker { Wav, Mode, Language }

/**
 * Languages the Audio Lab can benchmark. Every entry is a 1:1 offline bundle, so `zipformer_onnx`
 * picks the matching spec instead of always falling back to Thai.
 */
private val LAB_LANGUAGES = listOf("th" to "Thai", "en" to "English", "es" to "Spanish")

private fun labLanguageLabel(code: String): String =
    LAB_LANGUAGES.firstOrNull { it.first == code }?.second ?: "Thai"

/**
 * UI2 build of the Developer-Mode Audio Lab: pick any benchmark WAV already pushed to
 * `Android/data/<pkg>/files/audio_lab`, run it through a DSP/ASR mode, watch telemetry and write
 * the same compact JSON report consumed by `audio-lab/run_phone_benchmark.py`.
 */
@Composable
fun AudioBenchmarkScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val state by AudioBenchmarkRunner.state.collectAsStateWithLifecycle()
    val pendingLaunch by AudioBenchmarkRunner.launchRequest.collectAsStateWithLifecycle()
    val wavs = remember {
        AudioBenchmarkRunner.audioLabDir(context)
            .listFiles { file -> file.isFile && file.extension.equals("wav", ignoreCase = true) }
            ?.map { it.name }
            ?.sorted()
            .orEmpty()
    }
    var selectedWav by remember {
        mutableStateOf(state.wavName.takeIf { it in wavs } ?: wavs.firstOrNull().orEmpty())
    }
    var selectedMode by remember { mutableStateOf(state.mode) }
    var selectedLanguage by remember { mutableStateOf(state.language.ifBlank { "th" }) }
    var picker by remember { mutableStateOf<LabPicker?>(null) }
    val listState = rememberLazyListState()

    DisposableEffect(state.isRunning) {
        val window = (context as? Activity)?.window
        if (state.isRunning) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    LaunchedEffect(pendingLaunch) {
        val req = pendingLaunch ?: return@LaunchedEffect
        selectedWav = req.wavName
        selectedMode = req.mode
        selectedLanguage = req.language
        AudioBenchmarkRunner.consumeLaunchRequest()
        if (req.autoStart) {
            AudioBenchmarkRunner.start(
                context, req.wavName, req.mode, req.language, req.durationSec, req.micSource
            )
        }
    }

    LaunchedEffect(state.phrases.size) {
        if (state.phrases.isNotEmpty()) {
            listState.animateScrollToItem(4 + state.phrases.lastIndex)
        }
    }

    when (picker) {
        LabPicker.Wav -> G1SingleSelectScreen(
            title = "Benchmark WAV",
            options = wavs,
            selected = selectedWav,
            onSelect = { selectedWav = it; picker = null },
            onBack = { picker = null }
        )
        LabPicker.Mode -> G1SingleSelectScreen(
            title = "DSP / ASR mode",
            options = BenchmarkMode.entries.map { it.label },
            selected = selectedMode.label,
            onSelect = { label ->
                BenchmarkMode.entries.firstOrNull { it.label == label }?.let { selectedMode = it }
                picker = null
            },
            onBack = { picker = null }
        )
        LabPicker.Language -> G1SingleSelectScreen(
            title = "Benchmark language",
            options = LAB_LANGUAGES.map { it.second },
            selected = labLanguageLabel(selectedLanguage),
            onSelect = { label ->
                selectedLanguage = LAB_LANGUAGES.firstOrNull { it.second == label }?.first ?: "th"
                picker = null
            },
            onBack = { picker = null }
        )
        null -> G1Theme {
            G1Scaffold(
                title = "Audio Lab",
                onBack = {
                    AudioBenchmarkRunner.stop()
                    onBack()
                }
            ) { modifier ->
                Column(modifier = modifier.fillMaxSize()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item("telemetry") { TelemetryCard(state.status, state.progress, state.elapsedSec, state.totalSec) }
                        item("selectors") {
                            G1Group {
                                LabRow(
                                    label = "Benchmark WAV",
                                    value = selectedWav.ifBlank { "No WAVs found" },
                                    onClick = { if (wavs.isNotEmpty()) picker = LabPicker.Wav }
                                )
                                G1GroupDivider(indent = false)
                                LabRow(
                                    label = "Mode",
                                    value = selectedMode.label,
                                    onClick = { picker = LabPicker.Mode }
                                )
                                G1GroupDivider(indent = false)
                                LabRow(
                                    label = "Language",
                                    value = labLanguageLabel(selectedLanguage),
                                    onClick = { picker = LabPicker.Language }
                                )
                            }
                        }
                        item("metrics") {
                            G1Group {
                                LabRow(
                                    label = "Gate / sent",
                                    value = "${if (state.gateOpen) "OPEN" else "CLOSED"} \u00B7 " +
                                        String.format(Locale.US, "%.1f%%", state.sentPct)
                                )
                                G1GroupDivider(indent = false)
                                LabRow(
                                    label = "Inference",
                                    value = String.format(Locale.US, "%.2f ms/frame", state.avgInferMs)
                                )
                                G1GroupDivider(indent = false)
                                LabRow(
                                    label = "Silero / DF",
                                    value = String.format(Locale.US, "%.2f / %.2f", state.sileroProb, state.dfStrength)
                                )
                                G1GroupDivider(indent = false)
                                LabRow(
                                    label = "Target / gain",
                                    value = String.format(Locale.US, "%.1f dB / %.2fx", state.targetDb, state.activeGain)
                                )
                            }
                        }
                        if (state.partialText.isNotBlank()) {
                            item("partial") {
                                Text(
                                    text = "Live: ${state.partialText}",
                                    style = G1Type.RowValue,
                                    color = G1Colors.TextSecondary,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }
                        }
                        item("transcripts-header") {
                            G1SectionHeader("Transcripts  ${state.phrases.size}")
                        }
                        items(state.phrases, key = { it.elapsedSec }) { phrase ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                            ) {
                                Column {
                                    Text(
                                        text = "${String.format(Locale.US, "%.1f", phrase.elapsedSec)}s",
                                        style = G1Type.MetricCaption,
                                        color = G1Colors.TextDim
                                    )
                                    Text(
                                        text = phrase.text,
                                        style = G1Type.RowValue,
                                        color = G1Colors.TextPrimary
                                    )
                                }
                            }
                        }
                        state.error?.let { error ->
                            item("error") {
                                Text(
                                    text = error,
                                    style = G1Type.RowValue,
                                    color = G1Colors.Alert,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }
                        }
                        item("spacer") { Spacer(Modifier.height(8.dp)) }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        G1PrimaryAction(
                            label = when {
                                state.isRunning -> "Stop benchmark"
                                else -> "Run ${selectedMode.label}"
                            },
                            enabled = state.isRunning || wavs.isNotEmpty(),
                            onClick = {
                                if (state.isRunning) {
                                    AudioBenchmarkRunner.stop()
                                } else if (selectedWav.isNotBlank()) {
                                    AudioBenchmarkRunner.start(
                                        context, selectedWav, selectedMode, selectedLanguage
                                    )
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LabRow(label: String, value: String, onClick: () -> Unit = {}) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = G1Dimens.RowHeight)
            .g1Pressable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = label,
            style = G1Type.RowLabel,
            color = G1Colors.TextPrimary,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = G1Type.RowValue,
            color = G1Colors.TextSecondary,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1.3f)
        )
    }
}

@Composable
private fun TelemetryCard(status: String, progress: Float, elapsed: Float, total: Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
            .padding(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                G1Icon(
                    name = "icon_mic",
                    modifier = Modifier.size(20.dp),
                    tint = G1Colors.Highlight
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = status,
                    style = G1Type.RowLabel,
                    color = G1Colors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(G1Colors.Divider, RoundedCornerShape(2.dp))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(4.dp)
                        .background(G1Colors.Highlight, RoundedCornerShape(2.dp))
                )
            }
            Text(
                text = String.format(Locale.US, "%.1fs / %.1fs", elapsed, total),
                style = G1Type.MetricCaption,
                color = G1Colors.TextSecondary
            )
        }
    }
}

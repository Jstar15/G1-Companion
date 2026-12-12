package com.example.fahrplan.ui2.dev

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fahrplan.audio.AudioBenchmarkRunner
import com.example.fahrplan.audio.BenchmarkMode
import com.example.fahrplan.ui2.theme.G1Theme
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioBenchmarkScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val state by AudioBenchmarkRunner.state.collectAsStateWithLifecycle()
    val pendingLaunch by AudioBenchmarkRunner.launchRequest.collectAsStateWithLifecycle()
    var selectedWav by remember { mutableStateOf(state.wavName) }
    var selectedMode by remember { mutableStateOf(state.mode) }
    val listState = rememberLazyListState()

    // Keep screen awake during benchmark runs so Android SpeechRecognizer never throttles
    DisposableEffect(state.isRunning) {
        val window = (context as? Activity)?.window
        if (state.isRunning) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(pendingLaunch) {
        val req = pendingLaunch ?: return@LaunchedEffect
        selectedWav = req.wavName
        selectedMode = req.mode
        AudioBenchmarkRunner.consumeLaunchRequest()
        if (req.autoStart) {
            AudioBenchmarkRunner.start(context, req.wavName, req.mode, req.language, req.durationSec, req.micSource)
        }
    }

    LaunchedEffect(state.phrases.size) {
        if (state.phrases.isNotEmpty()) {
            listState.animateScrollToItem(state.phrases.lastIndex)
        }
    }

    G1Theme {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Audio Lab Benchmark (Dev)") },
                navigationIcon = {
                    IconButton(onClick = {
                        AudioBenchmarkRunner.stop()
                        onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // WAV selector
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("trimmed_set1_train.wav" to "Set 1 (Train)", "trimmed_set2_val.wav" to "Set 2 (Val)").forEach { (file, label) ->
                    FilterChip(
                        selected = selectedWav == file,
                        onClick = { if (!state.isRunning) selectedWav = file },
                        label = { Text(label) }
                    )
                }
            }

            // Mode selector
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BenchmarkMode.entries.forEach { m ->
                    FilterChip(
                        selected = selectedMode == m,
                        onClick = { if (!state.isRunning) selectedMode = m },
                        label = { Text(m.label) }
                    )
                }
            }

            // Start / Stop controls
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { AudioBenchmarkRunner.start(context, selectedWav, selectedMode, "th") },
                    enabled = !state.isRunning
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Run ${selectedMode.label}")
                }
                OutlinedButton(
                    onClick = { AudioBenchmarkRunner.stop() },
                    enabled = state.isRunning
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Stop")
                }
            }

            // Progress & Status
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(state.status, fontWeight = FontWeight.SemiBold)
                    LinearProgressIndicator(
                        progress = { state.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        String.format(
                            Locale.US,
                            "%.1fs / %.1fs  |  Gate: %s  |  Sent: %.1f%%  |  Infer: %.2f ms",
                            state.elapsedSec,
                            state.totalSec,
                            if (state.gateOpen) "OPEN" else "CLOSED",
                            state.sentPct,
                            state.avgInferMs
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        String.format(
                            Locale.US,
                            "Silero VAD: %.2f  |  DF: %.2f  |  HPF: %s  |  Target: %.1f dB  |  Gain: %.2fx",
                            state.sileroProb,
                            state.dfStrength,
                            if (state.highPassEnabled) "ON" else "OFF",
                            state.targetDb,
                            state.activeGain
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    state.error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // Live partial transcript
            if (state.partialText.isNotBlank()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Text(
                        text = "Live: ${state.partialText}",
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            // Committed phrases
            Text("Committed Thai Transcripts (${state.phrases.size})", fontWeight = FontWeight.SemiBold)
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(state.phrases) { phrase ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                String.format(Locale.US, "%5.1fs", phrase.elapsedSec),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(phrase.text, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
    }
}

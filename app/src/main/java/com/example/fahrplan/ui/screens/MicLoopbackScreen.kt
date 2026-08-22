package com.example.fahrplan.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fahrplan.manager.MicLoopbackManager
import com.example.fahrplan.ui.components.WaveformVisualizer
import com.example.fahrplan.viewmodel.ConnectionViewModel
import com.example.fahrplan.viewmodel.MicTestViewModel
import com.example.fahrplan.viewmodel.SettingsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MicLoopbackScreen(
    micTestViewModel: MicTestViewModel,
    settingsViewModel: SettingsViewModel,
    connectionViewModel: ConnectionViewModel,
    onBack: () -> Unit
) {
    val isConnected by connectionViewModel.isConnected.collectAsStateWithLifecycle()
    val isRecording by micTestViewModel.micLoopbackManager.isRecording.collectAsStateWithLifecycle()
    val isPlaying by micTestViewModel.micLoopbackManager.isPlaying.collectAsStateWithLifecycle()
    val amplitude by micTestViewModel.micLoopbackManager.amplitude.collectAsStateWithLifecycle()
    val audioSource by settingsViewModel.audioSource.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Mic Loopback") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).padding(16.dp).fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
        ) {
            Text(if (isConnected) "G1 Connected" else "G1 Disconnected", style = MaterialTheme.typography.headlineSmall)

            if (isConnected && audioSource == MicLoopbackManager.AudioSource.GLASSES) {
                Text(
                    text = "Press and hold the left TouchBar on your glasses to record.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Mic Source Selection
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Source:", style = MaterialTheme.typography.bodyLarge)
                Row {
                    FilterChip(
                        selected = audioSource == MicLoopbackManager.AudioSource.PHONE,
                        onClick = { settingsViewModel.setAudioSource(MicLoopbackManager.AudioSource.PHONE) },
                        label = { Text("Phone") },
                        enabled = !isRecording
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    FilterChip(
                        selected = audioSource == MicLoopbackManager.AudioSource.GLASSES,
                        onClick = { settingsViewModel.setAudioSource(MicLoopbackManager.AudioSource.GLASSES) },
                        label = { Text("G1 Glasses") },
                        enabled = !isRecording && isConnected
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Enhanced Waveform Visualization
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .background(Color.Black.copy(alpha = 0.05f), shape = MaterialTheme.shapes.medium)
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                if (isRecording) {
                    WaveformVisualizer(amplitude)
                } else {
                    val prompt = if (audioSource == MicLoopbackManager.AudioSource.GLASSES) "(Hold TouchBar)" else "(Start below)"
                    Text("Live Monitor Inactive $prompt", color = Color.Gray)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = { if (isRecording) micTestViewModel.stopMicRecording() else micTestViewModel.startMicRecording() },
                enabled = (audioSource == MicLoopbackManager.AudioSource.PHONE || isConnected) && !isPlaying,
                modifier = Modifier.fillMaxWidth().height(64.dp),
                colors = if (isRecording) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors()
            ) {
                val sourceText = if (audioSource == MicLoopbackManager.AudioSource.PHONE) "Phone" else "G1"
                Text(if (isRecording) "Stop Recording" else "Start Recording from $sourceText")
            }

            Button(
                onClick = { if (isPlaying) micTestViewModel.stopMicPlayback() else micTestViewModel.startMicPlayback() },
                enabled = !isRecording,
                modifier = Modifier.fillMaxWidth().height(64.dp),
                colors = if (isPlaying) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary) else ButtonDefaults.buttonColors()
            ) {
                Text(if (isPlaying) "Stop Playback" else "Playback Recording")
            }
        }
    }
}
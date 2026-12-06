package com.example.fahrplan.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fahrplan.controller.MicLoopbackController
import com.example.fahrplan.ui.components.AutoAudioTelemetryCard
import com.example.fahrplan.ui.components.LanguageDropdown
import com.example.fahrplan.ui.components.WaveformVisualizer
import com.example.fahrplan.viewmodel.AIAssistantViewModel
import com.example.fahrplan.viewmodel.AIChatMessage
import com.example.fahrplan.viewmodel.SettingsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AIAssistantScreen(
    aiViewModel: AIAssistantViewModel,
    settingsViewModel: SettingsViewModel,
    onBack: () -> Unit,
    onNavigateToSettings: () -> Unit
) {
    val isConnected by aiViewModel.isConnected.collectAsStateWithLifecycle()
    val streamToGlasses by settingsViewModel.streamToGlasses.collectAsStateWithLifecycle()
    val liveSource by settingsViewModel.liveTranslationSource.collectAsStateWithLifecycle()
    val availableBluetoothMics by settingsViewModel.availableBluetoothMics.collectAsStateWithLifecycle()
    val selectedBluetoothMicId by settingsViewModel.selectedBluetoothMicId.collectAsStateWithLifecycle()

    val selectedModel by aiViewModel.selectedModel.collectAsStateWithLifecycle()
    val isListening by aiViewModel.liveTranscriptionController.isListening.collectAsStateWithLifecycle()
    val audioTelemetry by aiViewModel.liveTranscriptionController.audioTelemetry.collectAsStateWithLifecycle()
    val developerMode by settingsViewModel.developerMode.collectAsStateWithLifecycle()
    val isAutoAdaptiveAudio by settingsViewModel.isAutoAdaptiveAudioEnabled.collectAsStateWithLifecycle()
    val amplitude by aiViewModel.liveTranscriptionController.amplitude.collectAsStateWithLifecycle()
    val messages by aiViewModel.messages.collectAsStateWithLifecycle()
    val streamingResponse by aiViewModel.streamingResponse.collectAsStateWithLifecycle()
    val statusText by aiViewModel.statusText.collectAsStateWithLifecycle()
    val errorMessage by aiViewModel.errorMessage.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        settingsViewModel.refreshBluetoothMics()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AI Assistant", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(16.dp)
                .fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            errorMessage?.let { err ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            if (developerMode) {
                AutoAudioTelemetryCard(
                    telemetry = audioTelemetry,
                    isAutoEnabled = isAutoAdaptiveAudio,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }

            // All-in-one Realtime Model Picker
            LanguageDropdown(
                label = "All-in-One AI Model",
                selectedCode = selectedModel,
                languages = aiViewModel.aiModelOptions.associateWith { it },
                onLanguageSelected = { aiViewModel.setModel(it) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isListening,
                textStyle = MaterialTheme.typography.bodyMedium
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Stream to Glasses Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Stream to G1 Glasses (0x54)",
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (isConnected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                )
                Switch(
                    checked = streamToGlasses,
                    onCheckedChange = { settingsViewModel.setStreamToGlasses(it) },
                    enabled = isConnected
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Mic Source Selection
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Mic:", style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = liveSource == MicLoopbackController.AudioSource.PHONE,
                        onClick = { settingsViewModel.setLiveTranslationSource(MicLoopbackController.AudioSource.PHONE) },
                        label = { Text("Phone") },
                        enabled = !isListening
                    )
                    FilterChip(
                        selected = liveSource == MicLoopbackController.AudioSource.BLUETOOTH,
                        onClick = {
                            settingsViewModel.refreshBluetoothMics()
                            settingsViewModel.setLiveTranslationSource(MicLoopbackController.AudioSource.BLUETOOTH)
                        },
                        label = { Text("BT") },
                        enabled = !isListening && availableBluetoothMics.isNotEmpty()
                    )
                    FilterChip(
                        selected = liveSource == MicLoopbackController.AudioSource.GLASSES,
                        onClick = { settingsViewModel.setLiveTranslationSource(MicLoopbackController.AudioSource.GLASSES) },
                        label = { Text("G1") },
                        enabled = !isListening && isConnected
                    )
                }
            }
            if (liveSource == MicLoopbackController.AudioSource.BLUETOOTH) {
                val activeBtName = availableBluetoothMics.firstOrNull { it.id == selectedBluetoothMicId }?.name
                    ?: availableBluetoothMics.firstOrNull()?.name
                if (activeBtName != null) {
                    Text(
                        text = "Headphone Mic: $activeBtName",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Waveform & Status
            Surface(
                modifier = Modifier.fillMaxWidth().height(76.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                shape = RoundedCornerShape(18.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isListening) {
                        WaveformVisualizer(amplitude)
                    } else {
                        Text(statusText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Chat History
            val listState = rememberLazyListState()
            LaunchedEffect(messages.size, streamingResponse) {
                val count = messages.size + if (streamingResponse.isNotEmpty()) 1 else 0
                if (count > 0) listState.animateScrollToItem(count - 1)
            }

            Surface(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                shape = RoundedCornerShape(20.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (messages.isEmpty() && streamingResponse.isEmpty()) {
                        item {
                            Text(
                                text = "Ask anything with your voice. Chat stays open for follow-up questions until you stop or double-tap the Right TouchBar.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    items(messages, key = { it.id }) { msg ->
                        AIChatBubble(msg)
                    }
                    if (streamingResponse.isNotEmpty()) {
                        item {
                            AIChatBubble(AIChatMessage(isUser = false, text = streamingResponse))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Start / Stop & Clear
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val buttonEnabled = liveSource != MicLoopbackController.AudioSource.GLASSES || isConnected || isListening
                Button(
                    onClick = {
                        if (isListening) aiViewModel.stopSession() else aiViewModel.startSession()
                    },
                    modifier = Modifier.weight(1f).height(52.dp),
                    enabled = buttonEnabled,
                    shape = RoundedCornerShape(26.dp),
                    colors = if (isListening) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    else ButtonDefaults.buttonColors()
                ) {
                    val srcLabel = when (liveSource) {
                        MicLoopbackController.AudioSource.PHONE -> "Phone"
                        MicLoopbackController.AudioSource.BLUETOOTH -> "BT"
                        MicLoopbackController.AudioSource.GLASSES -> "G1"
                    }
                    Text(if (isListening) "Stop AI Chat" else "Start AI ($srcLabel)", fontWeight = FontWeight.SemiBold)
                }

                OutlinedButton(
                    onClick = { aiViewModel.clearChat() },
                    modifier = Modifier.height(52.dp),
                    shape = RoundedCornerShape(26.dp)
                ) {
                    Text("Clear", fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Double-tap Left TouchBar to activate • Double-tap Right to close",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun AIChatBubble(msg: AIChatMessage) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (msg.isUser) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (msg.isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(
                    text = if (msg.isUser) "You" else "AI",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = msg.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (msg.isUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

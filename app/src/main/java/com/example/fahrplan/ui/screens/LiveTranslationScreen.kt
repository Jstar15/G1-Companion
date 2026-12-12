package com.example.fahrplan.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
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
import com.example.fahrplan.ui.components.PhraseItem
import com.example.fahrplan.ui.components.WaveformVisualizer
import com.example.fahrplan.viewmodel.ConnectionViewModel
import com.example.fahrplan.viewmodel.LiveTranslationViewModel
import com.example.fahrplan.viewmodel.SettingsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveTranslationScreen(
    liveTranslationViewModel: LiveTranslationViewModel,
    settingsViewModel: SettingsViewModel,
    connectionViewModel: ConnectionViewModel,
    onBack: () -> Unit,
    onNavigateToSettings: () -> Unit = {},
    onNavigateToModels: () -> Unit = {}
) {
    val isListening by liveTranslationViewModel.liveTranscriptionController.isListening.collectAsStateWithLifecycle()
val isStarting by liveTranslationViewModel.isStarting.collectAsStateWithLifecycle()
    val audioTelemetry by liveTranslationViewModel.liveTranscriptionController.audioTelemetry.collectAsStateWithLifecycle()
    val developerMode by settingsViewModel.developerMode.collectAsStateWithLifecycle()
    val isAutoAdaptiveAudio by settingsViewModel.isAutoAdaptiveAudioEnabled.collectAsStateWithLifecycle()
    val translatedPhrases by liveTranslationViewModel.translatedPhrases.collectAsStateWithLifecycle()
    val partialTranscript by liveTranslationViewModel.partialTranscript.collectAsStateWithLifecycle("")
    val amplitude by liveTranslationViewModel.liveTranscriptionController.amplitude.collectAsStateWithLifecycle()
    val whisperError by liveTranslationViewModel.whisperError.collectAsStateWithLifecycle()
    val translationError by liveTranslationViewModel.translationError.collectAsStateWithLifecycle()
    val generalError by liveTranslationViewModel.errorMessage.collectAsStateWithLifecycle()
    val isLocalModelInitializing by liveTranslationViewModel.isLocalModelInitializing.collectAsStateWithLifecycle()
    val isSpeakingTts by liveTranslationViewModel.isSpeaking.collectAsStateWithLifecycle()

    val sourceLanguage by settingsViewModel.sourceLanguage.collectAsStateWithLifecycle()
    val targetLanguage by settingsViewModel.targetLanguage.collectAsStateWithLifecycle()
    val whisperModel by settingsViewModel.whisperModel.collectAsStateWithLifecycle()
    val translateModel by settingsViewModel.translateModel.collectAsStateWithLifecycle()
    val isRNNoiseEnabled by settingsViewModel.isRNNoiseEnabled.collectAsStateWithLifecycle()
    val isDeepFilterEnabled by settingsViewModel.isDeepFilterEnabled.collectAsStateWithLifecycle()
    val isConnected by connectionViewModel.isConnected.collectAsStateWithLifecycle()
    val liveTranslationSource by settingsViewModel.liveTranslationSource.collectAsStateWithLifecycle()
    val availableBluetoothMics by settingsViewModel.availableBluetoothMics.collectAsStateWithLifecycle()
    val selectedBluetoothMicId by settingsViewModel.selectedBluetoothMicId.collectAsStateWithLifecycle()
    val supportedLanguages = settingsViewModel.supportedLanguages

    LaunchedEffect(Unit) {
        settingsViewModel.refreshMlKitLanguagePacks()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Live Translation") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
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
            // Local Model Initialization Status Display
            if (isLocalModelInitializing) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Initializing local ONNX model...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }

            // Error Display (API key / offline language pack / translation / whisper / device errors)
            val activeError = translationError ?: generalError ?: whisperError
            activeError?.let { error ->
                val isLanguagePackError = error.contains("language pack", ignoreCase = true) ||
                    error.contains("Open Models", ignoreCase = true)
                val isApiKeyError = error.contains("API key", ignoreCase = true) ||
                    error.contains("Open Settings", ignoreCase = true)
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = error,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (isLanguagePackError || isApiKeyError) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = if (isLanguagePackError) onNavigateToModels else onNavigateToSettings,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError
                                    )
                                ) {
                                    Text(if (isLanguagePackError) "Open Models" else "Open Settings")
                                }
                                TextButton(onClick = { liveTranslationViewModel.clearError() }) {
                                    Text("Dismiss", color = MaterialTheme.colorScheme.onErrorContainer)
                                }
                            }
                        }
                    }
                }
            }

            // Language Selection
            val isSourceLangLocked = SettingsViewModel.isSourceLanguageLockedForModel(whisperModel)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LanguageDropdown(
                    label = if (isSourceLangLocked) "Source (Locked)" else "Source",
                    selectedCode = sourceLanguage,
                    languages = supportedLanguages,
                    onLanguageSelected = { settingsViewModel.setSourceLanguage(it) },
                    modifier = Modifier.weight(1f),
                    enabled = !isSourceLangLocked
                )
                IconButton(
                    onClick = { settingsViewModel.swapLanguages() },
                    enabled = !isSourceLangLocked
                ) {
                    Icon(
                        Icons.Default.SwapHoriz,
                        contentDescription = "Swap Languages",
                        tint = if (isSourceLangLocked) {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                }
                LanguageDropdown(
                    label = "Target",
                    selectedCode = targetLanguage,
                    languages = supportedLanguages,
                    onLanguageSelected = { settingsViewModel.setTargetLanguage(it) },
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Model Selection
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LanguageDropdown(
                    label = "Whisper Model",
                    selectedCode = whisperModel,
                    languages = settingsViewModel.whisperModelOptions.associateWith { it },
                    onLanguageSelected = { settingsViewModel.setWhisperModel(it) },
                    modifier = Modifier.weight(1f),
                    enabled = !isListening,
                    textStyle = MaterialTheme.typography.bodyMedium
                )
                LanguageDropdown(
                    label = "Translate Model",
                    selectedCode = translateModel,
                    languages = settingsViewModel.translateModelOptions.associateWith { it },
                    onLanguageSelected = { settingsViewModel.setTranslateModel(it) },
                    modifier = Modifier.weight(1f),
                    enabled = !isListening,
                    textStyle = MaterialTheme.typography.bodyMedium
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Manual Noise Reduction Toggles (hidden when Auto-Adaptive Audio manages them)
            if (!isAutoAdaptiveAudio) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // RNNoise Toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = androidx.compose.ui.res.painterResource(android.R.drawable.stat_notify_chat),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Basic Noise Reduction (RNNoise)", style = MaterialTheme.typography.bodyLarge)
                        }
                        Switch(
                            checked = isRNNoiseEnabled,
                            onCheckedChange = { settingsViewModel.setRNNoiseEnabled(it) }
                        )
                    }

                    // DeepFilterNet Toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = androidx.compose.ui.res.painterResource(android.R.drawable.ic_menu_manage),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Deep Enhancement (Music Removal)", style = MaterialTheme.typography.bodyLarge)
                        }
                        Switch(
                            checked = isDeepFilterEnabled,
                            onCheckedChange = { settingsViewModel.setDeepFilterEnabled(it) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }

            // Mic Source Selection
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Mic:", style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = liveTranslationSource == MicLoopbackController.AudioSource.PHONE,
                        onClick = { settingsViewModel.setLiveTranslationSource(MicLoopbackController.AudioSource.PHONE) },
                        label = { Text("Phone") },
                        enabled = !isListening
                    )
                    FilterChip(
                        selected = liveTranslationSource == MicLoopbackController.AudioSource.BLUETOOTH,
                        onClick = {
                            settingsViewModel.refreshBluetoothMics()
                            settingsViewModel.setLiveTranslationSource(MicLoopbackController.AudioSource.BLUETOOTH)
                        },
                        label = { Text("BT") },
                        enabled = !isListening && availableBluetoothMics.isNotEmpty()
                    )
                    FilterChip(
                        selected = liveTranslationSource == MicLoopbackController.AudioSource.GLASSES,
                        onClick = { settingsViewModel.setLiveTranslationSource(MicLoopbackController.AudioSource.GLASSES) },
                        label = { Text("G1") },
                        enabled = !isListening && isConnected
                    )
                }
            }
            if (liveTranslationSource == MicLoopbackController.AudioSource.BLUETOOTH) {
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

            // In Developer Mode, show the OBS Audio Telemetry Card in place of the waveform box
            if (developerMode) {
                val isRecordingRaw by liveTranslationViewModel.liveTranscriptionController.isRecordingRawSample.collectAsStateWithLifecycle()
                val lastSavedRaw by liveTranslationViewModel.liveTranscriptionController.lastRawSampleName.collectAsStateWithLifecycle()
                val isNativeBypass = whisperModel == "Native (Android)" &&
                    android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU &&
                    liveTranslationSource != MicLoopbackController.AudioSource.GLASSES
                AutoAudioTelemetryCard(
                    telemetry = audioTelemetry,
                    isAutoEnabled = isAutoAdaptiveAudio,
                    isNativePhoneBypass = isNativeBypass,
                    isRecordingRaw = isRecordingRaw,
                    lastSavedRawFile = lastSavedRaw,
                    onToggleRecordRaw = { liveTranslationViewModel.liveTranscriptionController.toggleRawSampleRecording() }
                )
            } else {
                // Waveform visualizer
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(90.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
                    )
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isListening) {
                            WaveformVisualizer(amplitude)
                        } else {
                            Text("Microphone Off", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            val listState = rememberLazyListState()

            LaunchedEffect(translatedPhrases.size, partialTranscript) {
                if (translatedPhrases.isNotEmpty() || partialTranscript.isNotEmpty()) {
                    listState.animateScrollToItem(
                        if (partialTranscript.isNotEmpty()) translatedPhrases.size else translatedPhrases.size - 1
                    )
                }
            }

            Surface(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
                )
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(16.dp)
                ) {
                    items(translatedPhrases.size) { index ->
                        val phrase = translatedPhrases[index]
                        PhraseItem(
                            phrase = phrase,
                            onSpeak = { liveTranslationViewModel.speakPhrase(phrase, targetLanguage) },
                            isSpeaking = isSpeakingTts
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.1f)
                        )
                    }
                    if (partialTranscript.isNotEmpty()) {
                        item {
                            Text(
                                text = partialTranscript,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                    }
                    if (translatedPhrases.isEmpty() && partialTranscript.isEmpty()) {
                        item {
                            Text(
                                text = "Transcribed text will appear here...",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val buttonEnabled = liveTranslationSource != MicLoopbackController.AudioSource.GLASSES || isConnected || isListening

                Button(
                    onClick = {
                        if (isListening) liveTranslationViewModel.stopLiveTranscription()
                        else liveTranslationViewModel.startLiveTranscription()
                    },
                    modifier = Modifier.weight(1f).height(52.dp),
                    enabled = buttonEnabled && !isStarting,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp),
                    colors = if (isListening) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    else ButtonDefaults.buttonColors()
                ) {
                    val sourceText = when (liveTranslationSource) {
                        MicLoopbackController.AudioSource.PHONE -> "Phone"
                        MicLoopbackController.AudioSource.BLUETOOTH -> "BT"
                        MicLoopbackController.AudioSource.GLASSES -> "G1"
                    }
                    if (isStarting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Starting…", fontWeight = FontWeight.SemiBold)
                    } else {
                        Text(
                            when {
                                isListening -> "Stop"
                                !buttonEnabled -> "G1 connecting…"
                                else -> "Start from $sourceText"
                            },
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                OutlinedButton(
                    onClick = { liveTranslationViewModel.clearLiveTranscription() },
                    modifier = Modifier.height(52.dp),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp)
                ) {
                    Text("Clear", fontWeight = FontWeight.SemiBold)
                }
            }

            if (liveTranslationSource == MicLoopbackController.AudioSource.GLASSES && !isListening) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Tap Start or lift head to activate",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

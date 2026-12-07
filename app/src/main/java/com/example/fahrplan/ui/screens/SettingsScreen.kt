package com.example.fahrplan.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fahrplan.viewmodel.SettingsViewModel
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settingsViewModel: SettingsViewModel,
    onBack: () -> Unit
) {
    val themeMode by settingsViewModel.themeMode.collectAsStateWithLifecycle()
    val audioGain by settingsViewModel.audioGain.collectAsStateWithLifecycle()
    val isAdaptiveMicGainEnabled by settingsViewModel.isAdaptiveMicGainEnabled.collectAsStateWithLifecycle()
    val isAutoAdaptiveAudioEnabled by settingsViewModel.isAutoAdaptiveAudioEnabled.collectAsStateWithLifecycle()
    val isNeuralAdaptiveAudioEnabled by settingsViewModel.isNeuralAdaptiveAudioEnabled.collectAsStateWithLifecycle()
    val apiKey by settingsViewModel.apiKey.collectAsStateWithLifecycle()
    val whisperModel by settingsViewModel.whisperModel.collectAsStateWithLifecycle()
    val translateModel by settingsViewModel.translateModel.collectAsStateWithLifecycle()
    val streamToGlasses by settingsViewModel.streamToGlasses.collectAsStateWithLifecycle()
    val forceBitmapHud by settingsViewModel.forceBitmapHud.collectAsStateWithLifecycle()
    val hudTextWidth by settingsViewModel.hudTextWidth.collectAsStateWithLifecycle()
    val isSpeakerChangeDetectionEnabled by settingsViewModel.isSpeakerChangeDetectionEnabled.collectAsStateWithLifecycle()
    val isHighPassEnabled by settingsViewModel.isHighPassEnabled.collectAsStateWithLifecycle()
    val isRNNoiseEnabled by settingsViewModel.isRNNoiseEnabled.collectAsStateWithLifecycle()
    val isDeepFilterEnabled by settingsViewModel.isDeepFilterEnabled.collectAsStateWithLifecycle()
    val deepFilterStrength by settingsViewModel.deepFilterStrength.collectAsStateWithLifecycle()
    val isHardwareNSEnabled by settingsViewModel.isHardwareNSEnabled.collectAsStateWithLifecycle()
    val isHardwareAGCEnabled by settingsViewModel.isHardwareAGCEnabled.collectAsStateWithLifecycle()
    val yamnetThreshold by settingsViewModel.yamnetThreshold.collectAsStateWithLifecycle()
    val vadSensitivity by settingsViewModel.vadSensitivity.collectAsStateWithLifecycle()
    val isCloudVadEnabled by settingsViewModel.isCloudVadEnabled.collectAsStateWithLifecycle()
    val debounceDelayMs by settingsViewModel.debounceDelayMs.collectAsStateWithLifecycle()
    val vadSilenceFrames by settingsViewModel.vadSilenceFrames.collectAsStateWithLifecycle()
    val availableBluetoothMics by settingsViewModel.availableBluetoothMics.collectAsStateWithLifecycle()
    val selectedBluetoothMicId by settingsViewModel.selectedBluetoothMicId.collectAsStateWithLifecycle()
    val hudReadPace by settingsViewModel.hudReadPace.collectAsStateWithLifecycle()
    val developerMode by settingsViewModel.developerMode.collectAsStateWithLifecycle()

    var showApiKey by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            // Appearance Section
            SettingsSection(title = "Appearance") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("App Theme", style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { (mode, label) ->
                            FilterChip(
                                selected = themeMode == mode,
                                onClick = { settingsViewModel.setThemeMode(mode) },
                                label = { Text(label, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Audio Section
            SettingsSection(title = "Audio Capture") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Bluetooth Headphone Mic", style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = { settingsViewModel.refreshBluetoothMics() }) {
                            Text("Refresh")
                        }
                    }
                    if (availableBluetoothMics.isEmpty()) {
                        Text(
                            "Connect Bluetooth headphones/earbuds to select them as your mic source.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            availableBluetoothMics.forEach { bt ->
                                FilterChip(
                                    selected = selectedBluetoothMicId == bt.id,
                                    onClick = {
                                        settingsViewModel.setSelectedBluetoothMicId(bt.id)
                                        settingsViewModel.setLiveTranslationSource(com.example.fahrplan.controller.MicLoopbackController.AudioSource.BLUETOOTH)
                                    },
                                    label = { Text(bt.name) }
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("HUD Reading Pace", style = MaterialTheme.typography.titleSmall)
                        Text(
                            String.format(Locale.US, "%.2fx", hudReadPace),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        "Lower = faster catch-up, higher = more reading time per phrase.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = hudReadPace,
                        onValueChange = { settingsViewModel.setHudReadPace(it) },
                        valueRange = 0.5f..2.0f,
                        steps = 14
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            "Auto-Adaptive Audio (Beta)",
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "Monitors raw mic audio via YAMNet and automatically tunes DeepFilter, RNNoise, and Speech-Gated Gain for quiet, noisy, or music environments.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = isAutoAdaptiveAudioEnabled,
                        onCheckedChange = { settingsViewModel.setAutoAdaptiveAudioEnabled(it) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            "Neural Adaptive Audio (ONNX)",
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            "Uses causal ONNX policy + Silero VAD v5 + 400ms pre-roll speech gate. Falls back safely to rule engine if off or unavailable.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = isNeuralAdaptiveAudioEnabled,
                        enabled = isAutoAdaptiveAudioEnabled,
                        onCheckedChange = { settingsViewModel.setNeuralAdaptiveAudioEnabled(it) }
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Adaptive Mic Amplification")
                        Text(
                            "Slowly adjusts microphone gain for clearer transcription without aggressive pumping.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = isAdaptiveMicGainEnabled,
                        enabled = !isAutoAdaptiveAudioEnabled,
                        onCheckedChange = { settingsViewModel.setAdaptiveMicGainEnabled(it) }
                    )
                }

                Text(
                    if (isAutoAdaptiveAudioEnabled) {
                        "Audio Gain Boost: Auto-Managed"
                    } else {
                        "Audio Gain Boost: ${String.format(Locale.US, "%.1f", audioGain)}x"
                    }
                )
                Slider(
                    value = audioGain,
                    onValueChange = { settingsViewModel.setAudioGain(it) },
                    valueRange = 1.0f..150.0f,
                    steps = 15,
                    enabled = !isAdaptiveMicGainEnabled && !isAutoAdaptiveAudioEnabled
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))

                Text(
                    if (isAutoAdaptiveAudioEnabled) {
                        "Deep Enhancement Strength: Auto-Managed"
                    } else {
                        "Deep Enhancement Strength: ${(deepFilterStrength * 100).toInt()}%"
                    }
                )
                Slider(
                    value = deepFilterStrength,
                    onValueChange = { settingsViewModel.setDeepFilterStrength(it) },
                    valueRange = 0.0f..1.0f,
                    steps = 10,
                    enabled = !isAutoAdaptiveAudioEnabled
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("High-Pass Filter (80 Hz)")
                        Text(
                            "Filter out low-frequency rumble, wind, and mic handling noise (<80 Hz).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = isHighPassEnabled,
                        onCheckedChange = { settingsViewModel.setHighPassEnabled(it) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Basic Noise Reduction (RNNoise)")
                    Switch(
                        checked = isRNNoiseEnabled,
                        onCheckedChange = { settingsViewModel.setRNNoiseEnabled(it) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Deep Enhancement (DeepFilterNet)")
                    Switch(
                        checked = isDeepFilterEnabled,
                        onCheckedChange = { settingsViewModel.setDeepFilterEnabled(it) }
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Hardware Noise Suppressor")
                    Switch(
                        checked = isHardwareNSEnabled,
                        onCheckedChange = { settingsViewModel.setHardwareNSEnabled(it) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Hardware Gain Control (AGC)")
                    Switch(
                        checked = isHardwareAGCEnabled,
                        onCheckedChange = { settingsViewModel.setHardwareAGCEnabled(it) }
                    )
                }
            }

            // Intelligence Section
            SettingsSection(title = "Detection & VAD") {
                Text("Environment Detection Sensitivity: ${(yamnetThreshold * 100).toInt()}%")
                Slider(
                    value = yamnetThreshold,
                    onValueChange = { settingsViewModel.setYamnetThreshold(it) },
                    valueRange = 0.0f..1.0f,
                    steps = 10
                )

                Spacer(modifier = Modifier.height(8.dp))

                DropdownSetting(
                    label = "Transcription Sensitivity (VAD)",
                    selected = vadSensitivity,
                    options = listOf("NORMAL", "LOW_BITRATE", "AGGRESSIVE", "VERY_AGGRESSIVE"),
                    onSelect = { settingsViewModel.setVadSensitivity(it) }
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Cloud Silence Suppression (VAD)")
                        Text(
                            "Pause sending audio to OpenAI during silence to reduce API costs.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = isCloudVadEnabled,
                        onCheckedChange = { settingsViewModel.setCloudVadEnabled(it) }
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))

                Text("Transcript Flush Delay: ${debounceDelayMs}ms")
                Slider(
                    value = debounceDelayMs.toFloat(),
                    onValueChange = { settingsViewModel.setDebounceDelayMs(it.toLong()) },
                    valueRange = 300f..2500f,
                    steps = 21
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))

                Text("Local Silence Trigger Threshold: $vadSilenceFrames frames (~${vadSilenceFrames * 10}ms)")
                Slider(
                    value = vadSilenceFrames.toFloat(),
                    onValueChange = { settingsViewModel.setVadSilenceFrames(it.toInt()) },
                    valueRange = 10f..60f,
                    steps = 9
                )
            }

            // AI Models Section
            SettingsSection(title = "AI Configuration") {
                Text("OpenAI API Key", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { settingsViewModel.setApiKey(it) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("API Key") },
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(
                                if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = null
                            )
                        }
                    }
                )

                Spacer(modifier = Modifier.height(8.dp))

                DropdownSetting(
                    label = "Whisper Model",
                    selected = whisperModel,
                    options = settingsViewModel.whisperModelOptions,
                    onSelect = { settingsViewModel.setWhisperModel(it) }
                )

                DropdownSetting(
                    label = "Translation Model",
                    selected = translateModel,
                    options = settingsViewModel.translateModelOptions,
                    onSelect = { settingsViewModel.setTranslateModel(it) }
                )
            }

            // HUD Section
            SettingsSection(title = "G1 Glasses") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Stream to G1 Glasses")
                        Text(
                            "Send live translation and transcription text to your G1 HUD.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = streamToGlasses,
                        onCheckedChange = { settingsViewModel.setStreamToGlasses(it) }
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Force Bitmap HUD Rendering")
                        Text(
                            "Force bitmap mode for all text instead of native HUD font (automatically used for complex scripts like Thai or Arabic).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = forceBitmapHud,
                        onCheckedChange = { settingsViewModel.setForceBitmapHud(it) }
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))

                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("HUD Text Width")
                        Text(
                            text = "$hudTextWidth chars/line",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = "Applies to Translate, Transcribe, and AI Assistant on the glasses (default 33).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = hudTextWidth.toFloat(),
                        onValueChange = { settingsViewModel.setHudTextWidth(it.toInt()) },
                        valueRange = 18f..50f,
                        steps = 31
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Detect Speaker Changes")
                        Text(
                            "AI context detects when a different speaker starts and opens a fresh HUD page with '>> '.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = isSpeakerChangeDetectionEnabled,
                        onCheckedChange = { settingsViewModel.setSpeakerChangeDetectionEnabled(it) }
                    )
                }
            }

            SettingsSection(title = "Developer") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Developer Mode")
                        Text(
                            "Show Voice Notes and BLE Events tiles on the Home dashboard.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = developerMode,
                        onCheckedChange = { settingsViewModel.setDeveloperMode(it) }
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            border = androidx.compose.foundation.BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
            )
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                content()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DropdownSetting(
    label: String,
    selected: String,
    options: List<String>,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = it }
        ) {
            OutlinedTextField(
                value = selected,
                onValueChange = {},
                readOnly = true,
                modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable, true),
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors()
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option) },
                        onClick = {
                            onSelect(option)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}

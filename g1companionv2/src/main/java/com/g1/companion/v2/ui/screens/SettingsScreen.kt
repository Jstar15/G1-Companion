package com.g1.companion.v2.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.g1.companion.v2.enums.*
import com.g1.companion.v2.ui.theme.CyanAccent
import com.g1.companion.v2.ui.theme.DarkCardSurface
import com.g1.companion.v2.ui.theme.EmeraldGreen
import com.g1.companion.v2.viewmodel.SettingsViewModel
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onNavigateBack: () -> Unit
) {
    val config by viewModel.config.collectAsState()
    val scrollState = rememberScrollState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings & Calibration", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {

            // Section 1: Audio & Microphone
            SettingsSectionHeader("🎙 Audio & Input Source")
            Card(colors = CardDefaults.cardColors(containerColor = DarkCardSurface), shape = RoundedCornerShape(12.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Audio Source", color = CyanAccent, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AudioSourceType.entries.forEach { source ->
                            FilterChip(
                                selected = config.audioSource == source,
                                onClick = { viewModel.updateConfig { it.copy(audioSource = source) } },
                                label = { Text(source.displayName) }
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Text("Phone Microphone Gain Boost: ${String.format(Locale.US, "%.1f", config.phoneMicGain)}x", fontWeight = FontWeight.Bold, color = EmeraldGreen)
                    Slider(
                        value = config.phoneMicGain,
                        onValueChange = { gain -> viewModel.updateConfig { it.copy(phoneMicGain = gain) } },
                        valueRange = 1.0f..5.0f,
                        steps = 8
                    )

                    Text("G1 Glasses Microphone Gain Boost: ${String.format(Locale.US, "%.1f", config.glassesMicGain)}x", fontWeight = FontWeight.Bold, color = CyanAccent)
                    Slider(
                        value = config.glassesMicGain,
                        onValueChange = { gain -> viewModel.updateConfig { it.copy(glassesMicGain = gain) } },
                        valueRange = 1.0f..5.0f,
                        steps = 8
                    )
                }
            }

            // Section 2: VAD Tuning
            SettingsSectionHeader("🗣 Voice Activity Detection (VAD)")
            Card(colors = CardDefaults.cardColors(containerColor = DarkCardSurface), shape = RoundedCornerShape(12.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Silence Threshold: ${config.silenceThresholdMs} ms", fontWeight = FontWeight.Bold)
                    Slider(
                        value = config.silenceThresholdMs.toFloat(),
                        onValueChange = { val value = it.toLong(); viewModel.updateConfig { c -> c.copy(silenceThresholdMs = value) } },
                        valueRange = 100f..1000f
                    )

                    Text("Required Speech Duration: ${config.requiredSpeechDurationMs} ms", fontWeight = FontWeight.Bold)
                    Slider(
                        value = config.requiredSpeechDurationMs.toFloat(),
                        onValueChange = { val value = it.toLong(); viewModel.updateConfig { c -> c.copy(requiredSpeechDurationMs = value) } },
                        valueRange = 50f..500f
                    )

                    Text("Max Recording Duration: ${config.maxRecordingDurationMs} ms", fontWeight = FontWeight.Bold)
                    Slider(
                        value = config.maxRecordingDurationMs.toFloat(),
                        onValueChange = { val value = it.toLong(); viewModel.updateConfig { c -> c.copy(maxRecordingDurationMs = value) } },
                        valueRange = 1000f..10000f
                    )
                }
            }

            // Section 3: Speech Transcription
            SettingsSectionHeader("🤖 Speech Transcription Engine")
            Card(colors = CardDefaults.cardColors(containerColor = DarkCardSurface), shape = RoundedCornerShape(12.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Transcription Service", color = CyanAccent, fontWeight = FontWeight.Bold)
                    TranscriptionModel.entries.forEach { model ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = config.transcriptionService == model,
                                onClick = { viewModel.updateConfig { it.copy(transcriptionService = model) } }
                            )
                            Text(model.displayName, modifier = Modifier.padding(start = 8.dp))
                        }
                    }

                    OutlinedTextField(
                        value = config.openAiApiKey,
                        onValueChange = { key -> viewModel.updateConfig { it.copy(openAiApiKey = key) } },
                        label = { Text("OpenAI API Key") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Section 4: Translation Engine
            SettingsSectionHeader("🌐 Translation Engine")
            Card(colors = CardDefaults.cardColors(containerColor = DarkCardSurface), shape = RoundedCornerShape(12.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Enable Translation", fontWeight = FontWeight.Bold)
                        Switch(
                            checked = config.translationEnabled,
                            onCheckedChange = { enabled -> viewModel.updateConfig { it.copy(translationEnabled = enabled) } }
                        )
                    }

                    Text("Translation Service", color = CyanAccent, fontWeight = FontWeight.Bold)
                    TranslationModel.entries.forEach { model ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = config.translationService == model,
                                onClick = { viewModel.updateConfig { it.copy(translationService = model) } }
                            )
                            Text(model.displayName, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }

            // Section 5: G1 Glasses Display
            SettingsSectionHeader("🕶 G1 Glasses Display")
            Card(colors = CardDefaults.cardColors(containerColor = DarkCardSurface), shape = RoundedCornerShape(12.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Glasses Display Output", fontWeight = FontWeight.Bold)
                        Switch(
                            checked = config.glassesEnabled,
                            onCheckedChange = { enabled -> viewModel.updateConfig { it.copy(glassesEnabled = enabled) } }
                        )
                    }

                    GlassesDisplayMode.entries.forEach { mode ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = config.displayMode == mode,
                                onClick = { viewModel.updateConfig { it.copy(displayMode = mode) } }
                            )
                            Text(mode.displayName, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }

            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        modifier = Modifier.padding(top = 8.dp)
    )
}

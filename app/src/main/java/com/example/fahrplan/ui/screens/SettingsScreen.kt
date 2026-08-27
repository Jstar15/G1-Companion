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
    val audioGain by settingsViewModel.audioGain.collectAsStateWithLifecycle()
    val apiKey by settingsViewModel.apiKey.collectAsStateWithLifecycle()
    val whisperModel by settingsViewModel.whisperModel.collectAsStateWithLifecycle()
    val translateModel by settingsViewModel.translateModel.collectAsStateWithLifecycle()
    val streamToGlasses by settingsViewModel.streamToGlasses.collectAsStateWithLifecycle()
    val isRNNoiseEnabled by settingsViewModel.isRNNoiseEnabled.collectAsStateWithLifecycle()
    val isDeepFilterEnabled by settingsViewModel.isDeepFilterEnabled.collectAsStateWithLifecycle()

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
            // Audio Section
            SettingsSection(title = "Audio Capture") {
                Text("Audio Gain Boost: ${String.format(Locale.US, "%.1f", audioGain)}x")
                Slider(
                    value = audioGain,
                    onValueChange = { settingsViewModel.setAudioGain(it) },
                    valueRange = 1.0f..5.0f,
                    steps = 8
                )
                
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
                    Text("Stream Text to HUD")
                    Switch(
                        checked = streamToGlasses,
                        onCheckedChange = { settingsViewModel.setStreamToGlasses(it) }
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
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

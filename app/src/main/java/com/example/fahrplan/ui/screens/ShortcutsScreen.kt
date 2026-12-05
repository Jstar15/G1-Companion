package com.example.fahrplan.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.HeadsetMic
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.fahrplan.controller.MicLoopbackController
import com.example.fahrplan.core.G1ShortcutAction
import com.example.fahrplan.core.G1ShortcutTrigger
import com.example.fahrplan.viewmodel.SettingsViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ShortcutsScreen(
    settingsViewModel: SettingsViewModel,
    onBack: () -> Unit
) {
    val shortcutActions by settingsViewModel.shortcutActions.collectAsState()
    val defaultMicSource by settingsViewModel.defaultMicSource.collectAsState()
    val isConnected by settingsViewModel.isConnected.collectAsState()
    val bluetoothMics by settingsViewModel.availableBluetoothMics.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Shortcuts") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { settingsViewModel.resetShortcutsToDefaults() }) {
                        Icon(Icons.Default.RestartAlt, contentDescription = "Reset to defaults")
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Customize your default microphone and what each G1 glasses gesture triggers from anywhere.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Default Microphone Selector Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Mic,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Default Microphone",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (defaultMicSource == MicLoopbackController.AudioSource.GLASSES && !isConnected) {
                                    "Will auto-switch to G1 Mic as soon as glasses connect"
                                } else {
                                    "Used automatically when launching AI, Translate, or Transcribe"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val micOptions = listOf(
                            Triple(MicLoopbackController.AudioSource.GLASSES, "G1 Glasses", Icons.Default.HeadsetMic),
                            Triple(MicLoopbackController.AudioSource.PHONE, "Phone Mic", Icons.Default.PhoneAndroid),
                            Triple(MicLoopbackController.AudioSource.BLUETOOTH, "Bluetooth", Icons.Default.BluetoothAudio)
                        )
                        micOptions.forEach { (source, label, icon) ->
                            val selected = defaultMicSource == source
                            val enabled = source != MicLoopbackController.AudioSource.BLUETOOTH || bluetoothMics.isNotEmpty()
                            FilterChip(
                                selected = selected,
                                enabled = enabled,
                                onClick = { settingsViewModel.setDefaultMicSource(source) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = {
                                    Text(
                                        text = label,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            )
                        }
                    }
                }
            }

            G1ShortcutTrigger.entries.forEach { trigger ->
                val selected = shortcutActions[trigger] ?: trigger.defaultAction
                ShortcutTriggerCard(
                    trigger = trigger,
                    selectedAction = selected,
                    onSelectAction = { action ->
                        settingsViewModel.setShortcutAction(trigger, action)
                    }
                )
            }

            OutlinedButton(
                onClick = { settingsViewModel.resetShortcutsToDefaults() },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Reset to Defaults")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShortcutTriggerCard(
    trigger: G1ShortcutTrigger,
    selectedAction: G1ShortcutAction,
    onSelectAction: (G1ShortcutAction) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = triggerIcon(trigger),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = trigger.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = trigger.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                G1ShortcutAction.entries.forEach { action ->
                    val isSelected = (action == selectedAction)
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectAction(action) },
                        leadingIcon = {
                            Icon(
                                imageVector = actionIcon(action),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = {
                            Text(
                                text = action.label,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    )
                }
            }
        }
    }
}

private fun triggerIcon(trigger: G1ShortcutTrigger): ImageVector = when (trigger) {
    G1ShortcutTrigger.LEFT_DOUBLE_TAP -> Icons.Default.TouchApp
    G1ShortcutTrigger.RIGHT_DOUBLE_TAP -> Icons.Default.TouchApp
    G1ShortcutTrigger.HEAD_UP_TILT -> Icons.Default.KeyboardArrowUp
}

private fun actionIcon(action: G1ShortcutAction): ImageVector = when (action) {
    G1ShortcutAction.AI_ASSISTANT -> Icons.Default.AutoAwesome
    G1ShortcutAction.LIVE_TRANSLATE -> Icons.Default.Translate
    G1ShortcutAction.TRANSCRIBE -> Icons.Default.Subtitles
    G1ShortcutAction.CANCEL_ALL -> Icons.Default.Close
    G1ShortcutAction.NONE -> Icons.Default.Block
}

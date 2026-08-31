package com.example.fahrplan.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fahrplan.controller.MicLoopbackController
import com.example.fahrplan.ui.components.WaveformVisualizer
import com.example.fahrplan.viewmodel.ConnectionViewModel
import com.example.fahrplan.viewmodel.SettingsViewModel
import com.example.fahrplan.viewmodel.VoiceNote
import com.example.fahrplan.viewmodel.VoiceNotesViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MicLoopbackScreen(
    voiceNotesViewModel: VoiceNotesViewModel,
    settingsViewModel: SettingsViewModel,
    connectionViewModel: ConnectionViewModel,
    onBack: () -> Unit,
    onNavigateToSettings: () -> Unit = {}
) {
    val isConnected by connectionViewModel.isConnected.collectAsStateWithLifecycle()
    val isRecording by voiceNotesViewModel.micLoopbackController.isRecording.collectAsStateWithLifecycle()
    val amplitude by voiceNotesViewModel.micLoopbackController.amplitude.collectAsStateWithLifecycle()
    val audioSource by settingsViewModel.audioSource.collectAsStateWithLifecycle()
    val voiceNotes by voiceNotesViewModel.voiceNotes.collectAsStateWithLifecycle()
    val currentNote by voiceNotesViewModel.currentPlayingNote.collectAsStateWithLifecycle()
    val isPlaying by voiceNotesViewModel.isPlaying.collectAsStateWithLifecycle()
    val playbackPosition by voiceNotesViewModel.playbackPosition.collectAsStateWithLifecycle()
    val rnNoiseEnabled by voiceNotesViewModel.rnNoiseEnabled.collectAsStateWithLifecycle()
    val deepFilterEnabled by voiceNotesViewModel.deepFilterEnabled.collectAsStateWithLifecycle()
    val detectedEvents by voiceNotesViewModel.detectedEvents.collectAsStateWithLifecycle()

    var showDeleteDialog by remember { mutableStateOf<VoiceNote?>(null) }
    var showRenameDialog by remember { mutableStateOf<VoiceNote?>(null) }
    var newName by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Voice Notes") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                }
            )
        },
        bottomBar = {
            if (currentNote != null) {
                PlaybackControls(
                    note = currentNote!!,
                    isPlaying = isPlaying,
                    position = playbackPosition,
                    onPlayPause = { voiceNotesViewModel.playNote(currentNote!!) },
                    onSeek = { voiceNotesViewModel.seekTo(it) }
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Recording Controls
            RecordingHeader(
                isConnected = isConnected,
                isRecording = isRecording,
                audioSource = audioSource,
                amplitude = amplitude,
                rnNoiseEnabled = rnNoiseEnabled,
                deepFilterEnabled = deepFilterEnabled,
                detectedEvents = detectedEvents,
                onSourceChange = { settingsViewModel.setAudioSource(it) },
                onToggleRnNoise = { voiceNotesViewModel.toggleRnNoise() },
                onToggleDeepFilter = { voiceNotesViewModel.toggleDeepFilter() },
                onToggleRecording = {
                    if (isRecording) voiceNotesViewModel.stopMicRecording()
                    else voiceNotesViewModel.startMicRecording()
                }
            )

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                "My Recordings",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.fillMaxWidth(),
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(8.dp))

            if (voiceNotes.isEmpty()) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text("No recordings yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(voiceNotes) { note ->
                        VoiceNoteItem(
                            note = note,
                            isSelected = currentNote == note,
                            onPlay = { voiceNotesViewModel.playNote(note) },
                            onRename = {
                                newName = note.name
                                showRenameDialog = note
                            },
                            onDelete = { showDeleteDialog = note }
                        )
                    }
                }
            }
        }
    }

    // Dialogs
    if (showDeleteDialog != null) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = null },
            title = { Text("Delete Note") },
            text = { Text("Are you sure you want to delete this note?") },
            confirmButton = {
                TextButton(onClick = {
                    voiceNotesViewModel.deleteNote(showDeleteDialog!!)
                    showDeleteDialog = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = null }) { Text("Cancel") }
            }
        )
    }

    if (showRenameDialog != null) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = null },
            title = { Text("Rename Note") },
            text = {
                TextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    label = { Text("New Name") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    voiceNotesViewModel.renameNote(showRenameDialog!!, newName)
                    showRenameDialog = null
                }) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
fun RecordingHeader(
    isConnected: Boolean,
    isRecording: Boolean,
    audioSource: MicLoopbackController.AudioSource,
    amplitude: Float,
    rnNoiseEnabled: Boolean,
    deepFilterEnabled: Boolean,
    detectedEvents: List<Pair<String, Float>>,
    onSourceChange: (MicLoopbackController.AudioSource) -> Unit,
    onToggleRnNoise: () -> Unit,
    onToggleDeepFilter: () -> Unit,
    onToggleRecording: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Source:", style = MaterialTheme.typography.bodyLarge)
                Row {
                    FilterChip(
                        selected = audioSource == MicLoopbackController.AudioSource.PHONE,
                        onClick = { onSourceChange(MicLoopbackController.AudioSource.PHONE) },
                        label = { Text("Phone") },
                        enabled = !isRecording
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    FilterChip(
                        selected = audioSource == MicLoopbackController.AudioSource.GLASSES,
                        onClick = { onSourceChange(MicLoopbackController.AudioSource.GLASSES) },
                        label = { Text("G1 Glasses") },
                        enabled = !isRecording && isConnected
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Noise Suppression Controls
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // RNNoise Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (rnNoiseEnabled) Icons.Default.GppGood else Icons.Default.GppBad,
                            contentDescription = null,
                            tint = if (rnNoiseEnabled) MaterialTheme.colorScheme.primary else Color.Gray,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Basic Noise Suppression (RNNoise)", style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(
                        checked = rnNoiseEnabled,
                        onCheckedChange = { onToggleRnNoise() },
                        thumbContent = {
                            if (rnNoiseEnabled) {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(SwitchDefaults.IconSize))
                            }
                        }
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
                            imageVector = if (deepFilterEnabled) Icons.Default.AutoFixHigh else Icons.Default.AutoFixOff,
                            contentDescription = null,
                            tint = if (deepFilterEnabled) MaterialTheme.colorScheme.secondary else Color.Gray,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Deep Enhancement (Music Removal)", style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(
                        checked = deepFilterEnabled,
                        onCheckedChange = { onToggleDeepFilter() },
                        thumbContent = {
                            if (deepFilterEnabled) {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(SwitchDefaults.IconSize))
                            }
                        }
                    )
                }
            }

            if (isRecording) {
                Spacer(modifier = Modifier.height(8.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (detectedEvents.isNotEmpty()) {
                        detectedEvents.forEach { event ->
                            val isMusic = event.first.contains("Music", ignoreCase = true)
                            Surface(
                                color = if (isMusic)
                                    MaterialTheme.colorScheme.errorContainer
                                else MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Text(
                                    text = "${event.first} (${(event.second * 100).toInt()}%)",
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                                    color = if (isMusic)
                                        MaterialTheme.colorScheme.onErrorContainer
                                    else MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    } else {
                        Text(
                            "Analyzing environment...",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.Gray
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(100.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape = MaterialTheme.shapes.medium)
                    .padding(8.dp),
                contentAlignment = Alignment.Center
            ) {
                if (isRecording) {
                    WaveformVisualizer(amplitude)
                } else {
                    Text("Ready to record", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = onToggleRecording,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                enabled = audioSource != MicLoopbackController.AudioSource.GLASSES || isRecording,
                shape = RoundedCornerShape(26.dp),
                colors = if (isRecording) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors()
            ) {
                Icon(if (isRecording) Icons.Default.Stop else Icons.Default.Mic, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (isRecording) "Stop Recording" else "Start Recording", fontWeight = FontWeight.SemiBold)
            }

            if (audioSource == MicLoopbackController.AudioSource.GLASSES && !isRecording) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Lift head to activate",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
            }
        }
    }
}

@Composable
fun VoiceNoteItem(
    note: VoiceNote,
    isSelected: Boolean,
    onPlay: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val dateFormat = SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault())
    
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onPlay() },
        colors = if (isSelected) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isSelected) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = null,
                tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.Gray,
                modifier = Modifier.size(32.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(note.name, fontWeight = FontWeight.Bold)
                Text(
                    "${dateFormat.format(Date(note.timestamp))} • ${note.duration}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.Gray
                )
            }
            IconButton(onClick = onRename) {
                Icon(Icons.Default.Edit, contentDescription = "Rename", tint = Color.Gray)
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error.copy(alpha = 0.7f))
            }
        }
    }
}

@Composable
fun PlaybackControls(
    note: VoiceNote,
    isPlaying: Boolean,
    position: Int,
    onPlayPause: () -> Unit,
    onSeek: (Int) -> Unit
) {
    Surface(
        tonalElevation = 8.dp,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(note.name, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("${formatTime(position)} / ${note.duration}", style = MaterialTheme.typography.bodySmall)
            }
            
            Slider(
                value = position.toFloat(),
                onValueChange = { onSeek(it.toInt()) },
                valueRange = 0f..note.durationMs.toFloat().coerceAtLeast(1f),
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                IconButton(onClick = onPlayPause, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.PauseCircleFilled else Icons.Default.PlayCircleFilled,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

private fun formatTime(ms: Int): String {
    val minutes = TimeUnit.MILLISECONDS.toMinutes(ms.toLong())
    val seconds = TimeUnit.MILLISECONDS.toSeconds(ms.toLong()) % 60
    return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
}


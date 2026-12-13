package com.jstar.g1companion.ui2.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.jstar.g1companion.viewmodel.VoiceNotesViewModel

/**
 * Binds Quick Note to the existing voice-notes pipeline: the same hardware gesture (0x21 press/release
 * from the right TouchBar) toggles recording, and every saved WAV is listed, playable and deletable.
 */
@Composable
fun G1QuickNoteRoute(
    voiceNotes: VoiceNotesViewModel,
    isConnected: Boolean,
    onOpenNote: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit
) {
    val notes by voiceNotes.voiceNotes.collectAsState()
    val isRecording by voiceNotes.micLoopbackController.isRecording.collectAsState()
    val playing by voiceNotes.currentPlayingNote.collectAsState()
    val isPlaying by voiceNotes.isPlaying.collectAsState()
    val transcripts by voiceNotes.transcripts.collectAsState()
    val errorMessage by voiceNotes.errorMessage.collectAsState()

    G1QuickNoteScreen(
        isConnected = isConnected,
        isRecording = isRecording,
        notes = notes.map { note ->
            G1NoteRow(
                // Stable across renames: the path hash changed with the file name, which made the
                // detail route lose its note and pop the user back mid-rename.
                id = com.jstar.g1companion.viewmodel.noteStableId(note),
                name = com.jstar.g1companion.ui2.data.NoteTitles
                    .fromTranscript(transcripts[note.file.name].orEmpty())
                    ?: if (note.name.startsWith("Recording_")) "Quick note" else note.name,
                duration = note.duration,
                timestampMillis = note.timestamp
            )
        },
        playingId = if (isPlaying) playing?.let { com.jstar.g1companion.viewmodel.noteStableId(it) } else null,
        onRecord = { voiceNotes.startMicRecording() },
        onStopRecording = { voiceNotes.stopMicRecording() },
        onOpen = { row -> onOpenNote(row.id) },
        onPlay = { row ->
            notes.firstOrNull { com.jstar.g1companion.viewmodel.noteStableId(it) == row.id }
                ?.let { voiceNotes.playNote(it) }
        },
        onStopPlayback = { voiceNotes.stopPlayback() },
        onDelete = { row ->
            notes.firstOrNull { com.jstar.g1companion.viewmodel.noteStableId(it) == row.id }
                ?.let { voiceNotes.deleteNote(it) }
        },
        errorMessage = errorMessage,
        onOpenSettings = onOpenSettings,
        onBack = onBack
    )
}

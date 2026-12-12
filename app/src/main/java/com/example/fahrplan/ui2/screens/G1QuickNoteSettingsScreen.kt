package com.example.fahrplan.ui2.screens

import androidx.compose.runtime.Composable

/**
 * Quick Note settings: transcription behaviour and an explicit entry point into the notes list.
 */
@Composable
fun G1QuickNoteSettingsScreen(
    autoTranscribe: Boolean,
    transcriptCount: Int,
    onToggleAutoTranscribe: (Boolean) -> Unit,
    onClearTranscripts: () -> Unit,
    onOpenNotes: () -> Unit,
    onBack: () -> Unit
) {
    G1FeatureSettingsScreen(
        title = "Quick Note",
        sections = listOf(
            "Transcription" to listOf(
                G1SettingRow(
                    label = "Auto-transcribe",
                    switchValue = autoTranscribe,
                    onToggle = onToggleAutoTranscribe
                ),
                G1SettingRow(
                    label = "Clear transcripts",
                    value = "$transcriptCount saved",
                    onClick = onClearTranscripts
                )
            ),
            "Open" to listOf(
                G1SettingRow(label = "Quick Notes", value = "Open", onClick = onOpenNotes)
            )
        ),
        onBack = onBack
    )
}

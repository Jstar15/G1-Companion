package com.jstar.g1companion.ui2.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

private enum class QuickNotePicker { Language, Model }

/**
 * Quick Note settings: transcription language/model plus auto-transcribe and transcript cleanup.
 * The model/language pair is kept compatible (an offline bundle only offers its own language).
 */
@Composable
fun G1QuickNoteSettingsScreen(
    autoTranscribe: Boolean,
    transcriptCount: Int,
    languageLabel: String,
    languageOptions: List<String>,
    speechModelLabel: String,
    speechModelOptions: List<String>,
    onSelectLanguage: (String) -> Unit,
    onSelectSpeechModel: (String) -> Unit,
    onToggleAutoTranscribe: (Boolean) -> Unit,
    onClearTranscripts: () -> Unit,
    onOpenNotes: () -> Unit,
    onBack: () -> Unit
) {
    var picker by remember { mutableStateOf<QuickNotePicker?>(null) }

    when (picker) {
        QuickNotePicker.Language -> G1SingleSelectScreen(
            title = "Transcription language",
            options = languageOptions,
            selected = languageLabel,
            onSelect = { onSelectLanguage(it); picker = null },
            onBack = { picker = null }
        )
        QuickNotePicker.Model -> G1SingleSelectScreen(
            title = "Speech model",
            options = speechModelOptions,
            selected = speechModelLabel,
            onSelect = { onSelectSpeechModel(it); picker = null },
            onBack = { picker = null }
        )
        null -> G1FeatureSettingsScreen(
            title = "Quick Note",
            sections = listOf(
                "Transcription" to listOf(
                    G1SettingRow(
                        label = "Language",
                        value = languageLabel,
                        onClick = { picker = QuickNotePicker.Language }
                    ),
                    G1SettingRow(
                        label = "Speech model",
                        value = speechModelLabel,
                        onClick = { picker = QuickNotePicker.Model }
                    ),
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
}

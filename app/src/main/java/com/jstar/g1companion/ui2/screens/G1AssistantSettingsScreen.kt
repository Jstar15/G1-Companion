package com.jstar.g1companion.ui2.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * Companion AI settings: which model it talks to, which language it listens for, and history.
 *
 * The spoken language matters because the DeepSeek chat mode runs the regular recogniser in front of
 * the chat request; the realtime model detects the language itself.
 */
@Composable
fun G1AssistantSettingsScreen(
    model: String,
    transcribeModel: String = "Native (Android)",
    speechModelsValue: String = "Manage",
    language: String,
    voiceInput: String = "Phone",
    dspEnabled: Boolean = false,
    teleprompterSpeed: String = "1.0× (Normal)",
    historyCount: Int,
    onModel: () -> Unit,
    onTranscribeModel: () -> Unit = {},
    onSpeechModels: () -> Unit = {},
    onLanguage: () -> Unit,
    onVoiceInput: () -> Unit = {},
    onToggleDsp: (Boolean) -> Unit = {},
    onTeleprompterSpeed: () -> Unit = {},
    onClearHistory: () -> Unit,
    onBack: () -> Unit
) {
    var cleared by remember { mutableStateOf(false) }

    G1FeatureSettingsScreen(
        title = "Companion AI",
        sections = listOf(
            "Model" to listOf(
                G1SettingRow(label = "AI Model", value = model, onClick = onModel),
                G1SettingRow(label = "Transcribe Model", value = transcribeModel, onClick = onTranscribeModel),
                G1SettingRow(label = "Spoken language", value = language, onClick = onLanguage),
                G1SettingRow(label = "Speech Models", value = speechModelsValue, onClick = onSpeechModels)
            ),
            "Audio" to listOf(
                G1SettingRow(label = "Voice Input", value = voiceInput, onClick = onVoiceInput),
                G1SettingRow(
                    label = "Adaptive DSP",
                    switchValue = dspEnabled,
                    onToggle = onToggleDsp
                )
            ),
            "Glasses HUD" to listOf(
                G1SettingRow(
                    label = "Teleprompter speed",
                    value = teleprompterSpeed,
                    onClick = onTeleprompterSpeed
                )
            ),
            "History" to listOf(
                G1SettingRow(
                    label = "Clear history",
                    value = if (cleared) "Cleared" else "$historyCount saved",
                    onClick = {
                        cleared = true
                        onClearHistory()
                    }
                )
            )
        ),
        onBack = onBack
    )
}

package com.jstar.g1companion.ui2.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * Companion AI settings: which model it talks to, history management, and an explicit entry point
 * into the chat. Settings rows should configure a feature, not jump straight into it.
 */
@Composable
fun G1AssistantSettingsScreen(
    model: String,
    historyCount: Int,
    onModel: () -> Unit,
    onClearHistory: () -> Unit,
    onOpenChat: () -> Unit,
    onBack: () -> Unit
) {
    var cleared by remember { mutableStateOf(false) }

    G1FeatureSettingsScreen(
        title = "Companion AI",
        sections = listOf(
            "Model" to listOf(
                G1SettingRow(label = "AI Model", value = model, onClick = onModel)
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
            ),
            "Open" to listOf(
                G1SettingRow(label = "Companion AI chat", value = "Open", onClick = onOpenChat)
            )
        ),
        onBack = onBack
    )
}

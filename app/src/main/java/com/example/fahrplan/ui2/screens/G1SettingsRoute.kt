package com.example.fahrplan.ui2.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.example.fahrplan.viewmodel.SettingsViewModel

/**
 * Settings hub, rebuilt against `docs/ui-reference/05-settings.png`.
 *
 * Sections mirror the reference (`Features`, `General`) with our own `Companion` group appended so
 * nothing from the classic app is lost. Rows without an implementation yet are rendered inert
 * (value shown, no chevron) rather than pointing at a fake destination.
 */
@Composable
fun G1SettingsRoute(
    settings: SettingsViewModel,
    onBack: () -> Unit,
    onOpenTranslateSettings: () -> Unit,
    onOpenTranscribeSettings: () -> Unit,
    onOpenAssistant: () -> Unit,
    onOpenNavigate: () -> Unit,
    onOpenHeadUp: () -> Unit,
    onOpenAudioLab: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenApiKeys: () -> Unit,
    onOpenTheme: () -> Unit,
    onOpenNotification: () -> Unit,
    onReplayIntro: () -> Unit,
    onOpenGallery: () -> Unit
) {
    val developerMode by settings.developerMode.collectAsState()
    val hudReadPace by settings.hudReadPace.collectAsState()

    G1FeatureSettingsScreen(
        title = "Settings",
        sections = listOf(
            "Features" to listOf(
                G1SettingRow(label = "Notification", icon = "os_notification", onClick = onOpenNotification),
                G1SettingRow(label = "Translate", icon = "icon_trans", onClick = onOpenTranslateSettings),
                G1SettingRow(label = "Companion AI", icon = "icon_ai", onClick = onOpenAssistant),
                G1SettingRow(label = "Navigate", icon = "icon_navigate", onClick = onOpenNavigate),
                G1SettingRow(label = "Transcribe", icon = "icon_transcribe", onClick = onOpenTranscribeSettings),
                G1SettingRow(label = "Teleprompt", icon = "icon_teleprompt")
            ),
            "General" to listOf(
                G1SettingRow(label = "HeadUp Settings", icon = "icon_headup", onClick = onOpenHeadUp),
                G1SettingRow(label = "Wear Detection", icon = "icon_glasses", value = "On"),
                G1SettingRow(label = "System Language", value = "English"),
                G1SettingRow(label = "Speech Language", value = "English"),
                G1SettingRow(label = "Theme", value = "Automatic", onClick = onOpenTheme),
                G1SettingRow(label = "Access Control", icon = "icon_access_control"),
                G1SettingRow(label = "Reset Options", icon = "icon_restore")
            ),
            "Companion" to listOf(
                G1SettingRow(label = "Audio Lab", icon = "icon_mic", onClick = onOpenAudioLab),
                G1SettingRow(label = "Speech Models", icon = "icon_list", onClick = onOpenModels),
                G1SettingRow(label = "API Keys", icon = "icon_settings", onClick = onOpenApiKeys),
                G1SettingRow(
                    label = "Read Pace",
                    value = String.format(java.util.Locale.UK, "%.2fx", hudReadPace)
                ),
                G1SettingRow(
                    label = "Replay intro",
                    icon = "icon_restore",
                    onClick = onReplayIntro
                ),
                G1SettingRow(
                    label = "UI style guide",
                    icon = "icon_list",
                    onClick = onOpenGallery
                ),
                G1SettingRow(
                    label = "Developer Mode",
                    switchValue = developerMode,
                    onToggle = { settings.setDeveloperMode(it) }
                )
            )
        ),
        onBack = onBack
    )
}

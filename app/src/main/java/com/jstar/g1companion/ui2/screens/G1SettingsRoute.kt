package com.jstar.g1companion.ui2.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.jstar.g1companion.viewmodel.SettingsViewModel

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
    onOpenAssistantSettings: () -> Unit,
    onOpenNavigate: () -> Unit,
    onOpenHeadUp: () -> Unit,
    onOpenAudioLab: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenApiKeys: () -> Unit,
    onOpenTheme: () -> Unit,
    themeLabel: String = "Automatic",
    onOpenNotification: () -> Unit,
    onReplayIntro: () -> Unit,
    onOpenGallery: () -> Unit,
    onOpenCompanion: () -> Unit,
    onOpenDisplay: () -> Unit,
    onOpenReset: () -> Unit,
    onOpenQuickNoteSettings: () -> Unit,
    onOpenShortcuts: () -> Unit = {},
    onOpenTelepromptSettings: () -> Unit,
    onOpenBatteryOptimization: () -> Unit = {},
    onExportDiagnostics: () -> Unit = {},
    appVersionLabel: String = ""
) {
    val developerMode by settings.developerMode.collectAsState()
    val hudReadPace by settings.hudReadPace.collectAsState()

    G1FeatureSettingsScreen(
        title = "Settings",
        sections = listOf(
            "Features" to listOf(
                G1SettingRow(label = "Notification", icon = "os_notification_bell.png", onClick = onOpenNotification),
                G1SettingRow(label = "Translate", icon = "icon_trans", onClick = onOpenTranslateSettings),
                G1SettingRow(label = "Companion AI", icon = "icon_ai", onClick = onOpenAssistantSettings),
                G1SettingRow(label = "Navigate Settings", icon = "icon_navigate", onClick = onOpenNavigate),
                G1SettingRow(label = "Transcribe", icon = "icon_transcribe", onClick = onOpenTranscribeSettings),
                G1SettingRow(
                    label = "Teleprompt",
                    icon = "icon_teleprompt",
                    onClick = onOpenTelepromptSettings
                ),
                G1SettingRow(label = "Quick Note", icon = "icon_quick_note", onClick = onOpenQuickNoteSettings),
                // Pocked-mode entry point: the TouchBar gestures are how you start Transcribe /
                // Translate / the assistant without touching the phone.
                G1SettingRow(label = "Gestures & Shortcuts", icon = "icon_tap", onClick = onOpenShortcuts),
            ),
            "General" to listOf(
                G1SettingRow(label = "Display Position", icon = "icon_detail_24", onClick = onOpenDisplay),
                G1SettingRow(label = "HeadUp Settings", icon = "os_settings_up_angle.png", onClick = onOpenHeadUp),
                G1SettingRow(label = "Theme", value = themeLabel, onClick = onOpenTheme),
                G1SettingRow(label = "Reset Options", icon = "icon_restore", onClick = onOpenReset)
            ),
            "Companion" to listOf(
                G1SettingRow(label = "Audio & Reading", icon = "icon_mic", onClick = onOpenCompanion),
                G1SettingRow(label = "Speech Models", icon = "icon_inbox", onClick = onOpenModels),
                G1SettingRow(label = "API Keys", icon = "icon_settings", onClick = onOpenApiKeys),
                G1SettingRow(
                    label = "Replay intro",
                    icon = "icon_restore",
                    onClick = onReplayIntro
                ),
                G1SettingRow(
                    label = "UI style guide",
                    icon = "icon_list",
                    onClick = onOpenGallery
                )
            ),
            "Battery" to listOf(
                // Samsung/OnePlus/Xiaomi kill background BLE + mic services unless the user exempts
                // the app. This row opens the system screen that does exactly that.
                G1SettingRow(
                    label = "Battery Optimization",
                    icon = "icon_settings",
                    onClick = onOpenBatteryOptimization
                )
            ),
            "Developer" to buildList {
                add(
                    G1SettingRow(
                        label = "Developer Mode",
                        switchValue = developerMode,
                        onToggle = { settings.setDeveloperMode(it) }
                    )
                )
                if (developerMode) {
                    add(
                        G1SettingRow(
                            label = "Export Diagnostics",
                            icon = "icon_list",
                            value = "No keys or transcripts",
                            onClick = onExportDiagnostics
                        )
                    )
                }
            }
        ),
        onBack = onBack,
        footnote = buildString {
            append("Independent companion for Even Realities G1 (firmware 1.6.6). ")
            append("Not affiliated with, endorsed by, or supported by Even Realities. ")
            append("All audio processing stays on this device unless you pick a cloud engine.")
            if (appVersionLabel.isNotBlank()) append("\nVersion $appVersionLabel")
        }
    )
}

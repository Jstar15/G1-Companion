package com.jstar.g1companion.ui2.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.util.Locale

/** The three mic sources our pipeline supports, with their human labels. */
val G1MicSources: List<Pair<String, String>> = listOf(
    "PHONE" to "Phone",
    "BLUETOOTH" to "Bluetooth",
    "GLASSES" to "G1 Glasses",
    "MIXED" to "Mixed (G1 + Phone/BT)"
)

fun micSourceLabel(source: com.jstar.g1companion.service.MicLoopbackController.AudioSource): String =
    G1MicSources.firstOrNull { it.first == source.name }?.second ?: "Phone"

/** Read-pace presets (multiplier of the reference's dwell time). */
val G1ReadPaces: List<Float> = listOf(0.8f, 1.0f, 1.2f, 1.5f, 2.0f)

fun readPaceLabel(pace: Float): String = String.format(Locale.UK, "%.2fx", pace)

private enum class CompanionPicker { Mic, Pace }

/**
 * Companion settings - the home for controls that are ours rather than the reference's: mic source,
 * HUD read pace, and the developer surfaces (models, audio lab, API keys, developer mode).
 *
 * Everything here writes to the same `SettingsViewModel` the classic screens use, so behaviour is
 * shared rather than duplicated.
 */
@Composable
fun G1CompanionSettingsScreen(
    micSource: String,
    readPace: Float,
    developerMode: Boolean,
    autoAdaptiveAudio: Boolean = true,
    neuralAdaptiveAudio: Boolean = true,
    rnNoise: Boolean = true,
    deepFilter: Boolean = true,
    onSetMicSource: (String) -> Unit,
    onSetReadPace: (Float) -> Unit,
    onOpenModels: () -> Unit,
    onOpenAudioLab: () -> Unit,
    onOpenAdvancedAudio: () -> Unit,
    onOpenApiKeys: () -> Unit,
    onOpenEventLog: () -> Unit,
    onOpenMicTest: () -> Unit,
    onOpenTouchBar: () -> Unit,
    onToggleAutoAdaptive: (Boolean) -> Unit = {},
    onToggleNeuralAdaptive: (Boolean) -> Unit = {},
    onToggleRnNoise: (Boolean) -> Unit = {},
    onToggleDeepFilter: (Boolean) -> Unit = {},
    onBack: () -> Unit
) {
    var picker by remember { mutableStateOf<CompanionPicker?>(null) }

    when (picker) {
        CompanionPicker.Mic -> {
            G1SingleSelectScreen(
                title = "Mic Source",
                options = G1MicSources.map { it.second },
                selected = G1MicSources.firstOrNull { it.first == micSource }?.second ?: "Phone",
                onSelect = { label ->
                    G1MicSources.firstOrNull { it.second == label }?.let { onSetMicSource(it.first) }
                    picker = null
                },
                onBack = { picker = null }
            )
            return
        }
        CompanionPicker.Pace -> {
            G1SingleSelectScreen(
                title = "Read Pace",
                options = G1ReadPaces.map { readPaceLabel(it) },
                selected = readPaceLabel(readPace),
                onSelect = { label ->
                    G1ReadPaces.firstOrNull { readPaceLabel(it) == label }?.let { onSetReadPace(it) }
                    picker = null
                },
                onBack = { picker = null }
            )
            return
        }
        null -> Unit
    }

    G1FeatureSettingsScreen(
        title = "Companion",
        sections = listOf(
            "Audio & Reading" to listOf(
                G1SettingRow(
                    label = "Mic Source",
                    value = G1MicSources.firstOrNull { it.first == micSource }?.second ?: "Phone",
                    onClick = { picker = CompanionPicker.Mic }
                ),
                G1SettingRow(
                    label = "Read Pace",
                    value = readPaceLabel(readPace),
                    onClick = { picker = CompanionPicker.Pace }
                ),
                G1SettingRow(
                    label = "Audio & HUD (Advanced)",
                    onClick = onOpenAdvancedAudio
                )
            ),
            "Glasses" to listOf(
                // The TouchBar gestures are what let the phone stay in a pocket: a double-tap can start
                // Transcribe, Translate or the AI assistant without touching the screen.
                G1SettingRow(
                    label = "Gestures & Shortcuts",
                    value = "TouchBar",
                    icon = "icon_tap",
                    onClick = onOpenTouchBar
                )
            ),
            "Adaptive Sound" to listOf(
                G1SettingRow(
                    label = "Adaptive sound",
                    switchValue = autoAdaptiveAudio,
                    onToggle = onToggleAutoAdaptive
                ),
                G1SettingRow(
                    label = "Neural engine",
                    switchValue = neuralAdaptiveAudio,
                    switchEnabled = autoAdaptiveAudio,
                    onToggle = onToggleNeuralAdaptive
                ),
                G1SettingRow(
                    label = "Noise suppression",
                    switchValue = rnNoise,
                    switchEnabled = !autoAdaptiveAudio,
                    onToggle = onToggleRnNoise
                ),
                G1SettingRow(
                    label = "Deep noise removal",
                    switchValue = deepFilter,
                    switchEnabled = !autoAdaptiveAudio,
                    onToggle = onToggleDeepFilter
                )
            ),
            "Developer" to buildList {
                add(G1SettingRow(label = "Speech Models", icon = "icon_inbox", onClick = onOpenModels))
                if (developerMode) {
                    add(G1SettingRow(label = "Audio Lab Benchmark", icon = "icon_mic", onClick = onOpenAudioLab))
                    add(G1SettingRow(label = "Event Log", icon = "icon_list", onClick = onOpenEventLog))
                    add(G1SettingRow(label = "Mic Test", icon = "icon_mic", onClick = onOpenMicTest))
                }
                add(G1SettingRow(label = "API Keys", icon = "icon_settings", onClick = onOpenApiKeys))
            }
        ),
        onBack = onBack
    )
}

package com.example.fahrplan.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.fahrplan.controller.MicLoopbackController
import com.example.fahrplan.ui2.components.G1Group
import com.example.fahrplan.ui2.components.G1GroupDivider
import com.example.fahrplan.ui2.components.G1HelperText
import com.example.fahrplan.ui2.components.G1Scaffold
import com.example.fahrplan.ui2.components.G1SectionHeader
import com.example.fahrplan.ui2.components.g1Pressable
import com.example.fahrplan.ui2.theme.G1Colors
import com.example.fahrplan.ui2.theme.G1Dimens
import com.example.fahrplan.ui2.theme.G1Theme
import com.example.fahrplan.ui2.theme.G1Type
import com.example.fahrplan.viewmodel.SettingsViewModel
import com.example.fahrplan.viewmodel.WalkieTalkieController

private enum class WalkiePicker { ALang, AMic, AAsr, ATranslate, BLang, BMic, BAsr, BTranslate }

/** Per-side microphone and language assignment for Walkie Talkie. */
@Composable
fun G1WalkieTalkieSettingsScreen(
    controller: WalkieTalkieController,
    settings: SettingsViewModel,
    onBack: () -> Unit
) {
    var picker by remember { mutableStateOf<WalkiePicker?>(null) }
    val languageNames = settings.supportedLanguages.keys.toList()
    val micNames = G1MicSources.map { it.second }

    val languageCodes = settings.supportedLanguages
    fun codeFor(label: String): String =
        languageCodes[label] ?: languageCodes.entries.firstOrNull { it.value == label }?.value ?: label

    fun labelFor(code: String): String =
        languageCodes.entries.firstOrNull { it.value == code }?.key ?: code.uppercase()

    when (picker) {
        WalkiePicker.ALang -> G1SingleSelectScreen(
            title = "Person A language",
            options = languageNames,
            selected = labelFor(controller.sideA.languageCode),
            onSelect = { controller.setLanguage(0, codeFor(it)); picker = null },
            onBack = { picker = null }
        )
        WalkiePicker.BLang -> G1SingleSelectScreen(
            title = "Person B language",
            options = languageNames,
            selected = labelFor(controller.sideB.languageCode),
            onSelect = { controller.setLanguage(1, codeFor(it)); picker = null },
            onBack = { picker = null }
        )
        WalkiePicker.AMic -> G1SingleSelectScreen(
            title = "Person A microphone",
            options = micNames,
            selected = G1MicSources.firstOrNull { it.first == controller.sideA.mic.name }?.second
                ?: "Phone",
            onSelect = { label ->
                G1MicSources.firstOrNull { it.second == label }?.let {
                    MicLoopbackController.AudioSource.entries
                        .firstOrNull { source -> source.name == it.first }
                        ?.let { source -> controller.setMic(0, source) }
                }
                picker = null
            },
            onBack = { picker = null }
        )
        WalkiePicker.AAsr -> G1SingleSelectScreen(
            title = "Person A speech model",
            options = settings.whisperModelOptions,
            selected = controller.sideA.asrModel,
            onSelect = { controller.setAsrModel(0, it); picker = null },
            onBack = { picker = null }
        )
        WalkiePicker.ATranslate -> G1SingleSelectScreen(
            title = "Person A translation model",
            options = settings.translateModelOptions,
            selected = controller.sideA.translationModel,
            onSelect = { controller.setTranslationModel(0, it); picker = null },
            onBack = { picker = null }
        )
        WalkiePicker.BMic -> G1SingleSelectScreen(
            title = "Person B microphone",
            options = micNames,
            selected = G1MicSources.firstOrNull { it.first == controller.sideB.mic.name }?.second
                ?: "Phone",
            onSelect = { label ->
                G1MicSources.firstOrNull { it.second == label }?.let {
                    MicLoopbackController.AudioSource.entries
                        .firstOrNull { source -> source.name == it.first }
                        ?.let { source -> controller.setMic(1, source) }
                }
                picker = null
            },
            onBack = { picker = null }
        )
        WalkiePicker.BAsr -> G1SingleSelectScreen(
            title = "Person B speech model",
            options = settings.whisperModelOptions,
            selected = controller.sideB.asrModel,
            onSelect = { controller.setAsrModel(1, it); picker = null },
            onBack = { picker = null }
        )
        WalkiePicker.BTranslate -> G1SingleSelectScreen(
            title = "Person B translation model",
            options = settings.translateModelOptions,
            selected = controller.sideB.translationModel,
            onSelect = { controller.setTranslationModel(1, it); picker = null },
            onBack = { picker = null }
        )
        null -> G1Theme {
            G1Scaffold(title = "Walkie Talkie settings", onBack = onBack) { modifier ->
                Column(
                    modifier = modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    Spacer(Modifier.height(G1Dimens.GroupGap))
                    G1SectionHeader("Person A")
                    G1Group {
                        SettingRow(
                            label = "Language",
                            value = labelFor(controller.sideA.languageCode),
                            onClick = { picker = WalkiePicker.ALang }
                        )
                        G1GroupDivider(indent = false)
                        SettingRow(
                            label = "Microphone",
                            value = G1MicSources.firstOrNull { it.first == controller.sideA.mic.name }
                                ?.second ?: "Phone",
                            onClick = { picker = WalkiePicker.AMic }
                        )
                        G1GroupDivider(indent = false)
                        SettingRow(
                            label = "Speech model",
                            value = controller.sideA.asrModel,
                            onClick = { picker = WalkiePicker.AAsr }
                        )
                        G1GroupDivider(indent = false)
                        SettingRow(
                            label = "Translation model",
                            value = controller.sideA.translationModel,
                            onClick = { picker = WalkiePicker.ATranslate }
                        )
                    }

                    G1SectionHeader("Person B")
                    G1Group {
                        SettingRow(
                            label = "Language",
                            value = labelFor(controller.sideB.languageCode),
                            onClick = { picker = WalkiePicker.BLang }
                        )
                        G1GroupDivider(indent = false)
                        SettingRow(
                            label = "Microphone",
                            value = G1MicSources.firstOrNull { it.first == controller.sideB.mic.name }
                                ?.second ?: "Phone",
                            onClick = { picker = WalkiePicker.BMic }
                        )
                        G1GroupDivider(indent = false)
                        SettingRow(
                            label = "Speech model",
                            value = controller.sideB.asrModel,
                            onClick = { picker = WalkiePicker.BAsr }
                        )
                        G1GroupDivider(indent = false)
                        SettingRow(
                            label = "Translation model",
                            value = controller.sideB.translationModel,
                            onClick = { picker = WalkiePicker.BTranslate }
                        )
                    }

                    G1SectionHeader("Conversation")
                    G1Group {
                        SettingRow(
                            label = "Swap languages",
                            value = labelFor(controller.sideB.languageCode) + " \u2194 " +
                                labelFor(controller.sideA.languageCode),
                            onClick = { controller.swapLanguages() }
                        )
                    }
                    G1HelperText(
                        "Use one Glasses mic and one Phone mic for simultaneous capture. Models are " +
                            "independent per person; Local Offline is Thai/English only."
                    )
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun SettingRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(G1Dimens.RowHeight)
            .g1Pressable(onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, style = G1Type.RowLabel, color = G1Colors.TextPrimary)
        Text(text = value, style = G1Type.RowValue, color = G1Colors.TextSecondary)
    }
}

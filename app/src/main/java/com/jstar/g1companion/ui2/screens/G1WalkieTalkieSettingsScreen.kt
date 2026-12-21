package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.service.MicLoopbackController
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type
import com.jstar.g1companion.viewmodel.SettingsViewModel
import com.jstar.g1companion.viewmodel.WalkieTalkieController

private enum class WalkiePicker { ALang, AAsr, ATranslate, BLang, BAsr, BTranslate, Mic }

/** Per-side microphone and language assignment for Walkie Talkie. */
@Composable
fun G1WalkieTalkieSettingsScreen(
    controller: WalkieTalkieController,
    settings: SettingsViewModel,
    onBack: () -> Unit
) {
    var picker by remember { mutableStateOf<WalkiePicker?>(null) }
    val languageCodes = settings.supportedLanguages
    val asrOptions = remember(settings) {
        buildList {
            add("Native (Android)")
            com.jstar.g1companion.download.ZipformerModelSpec.ALL.forEach { add(it.modelName) }
            add("gpt-realtime-2.1-mini")
        }
    }
    val micNames = G1MicSources.map { it.second }

    fun codeFor(label: String): String =
        languageCodes[label] ?: languageCodes.entries.firstOrNull { it.value == label }?.value ?: label

    fun labelFor(code: String): String =
        languageCodes.entries.firstOrNull { it.value == code }?.key ?: code.uppercase()

    fun languagesFor(asrModel: String): List<String> {
        // A 1:1 ONNX bundle (e.g. Offline Thai) can only decode its own language, so show just it.
        SettingsViewModel.lockedSourceLanguageForModel(asrModel)?.let { return listOf(labelFor(it)) }
        return settings.sourceLanguagesForModel(asrModel).keys.sorted()
    }

    val aLanguageNames = languagesFor(controller.sideA.asrModel)
    val bLanguageNames = languagesFor(controller.sideB.asrModel)

    when (picker) {
        WalkiePicker.ALang -> G1SingleSelectScreen(
            title = "Person A language",
            options = aLanguageNames,
            selected = labelFor(controller.sideA.languageCode),
            onSelect = { controller.setLanguage(0, codeFor(it)); picker = null },
            onBack = { picker = null }
        )
        WalkiePicker.BLang -> G1SingleSelectScreen(
            title = "Person B language",
            options = bLanguageNames,
            selected = labelFor(controller.sideB.languageCode),
            onSelect = { controller.setLanguage(1, codeFor(it)); picker = null },
            onBack = { picker = null }
        )
        WalkiePicker.Mic -> G1SingleSelectScreen(
            title = "Shared microphone",
            options = micNames,
            selected = G1MicSources.firstOrNull { it.first == controller.sharedMic.name }?.second
                ?: "Phone",
            onSelect = { label ->
                G1MicSources.firstOrNull { it.second == label }?.let {
                    MicLoopbackController.AudioSource.entries
                        .firstOrNull { source -> source.name == it.first }
                        ?.let { source -> controller.setMic(source) }
                }
                picker = null
            },
            onBack = { picker = null }
        )
        WalkiePicker.AAsr -> G1SingleSelectScreen(
            title = "Person A speech model",
            options = asrOptions,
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
        WalkiePicker.BAsr -> G1SingleSelectScreen(
            title = "Person B speech model",
            options = asrOptions,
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
                        G1GroupDivider(indent = false)
                        SettingRow(
                            label = "Shared microphone",
                            value = G1MicSources.firstOrNull { it.first == controller.sharedMic.name }
                                ?.second ?: "Phone",
                            onClick = { picker = WalkiePicker.Mic }
                        )
                        G1GroupDivider(indent = false)
                        SettingRow(
                            label = "Auto language detector",
                            value = if (controller.useTrainedHead) "Trained head (beta)" else "Whisper (tuned)",
                            onClick = { controller.toggleTrainedHead() }
                        )
                    }
                    G1HelperText(
                        "Trained head only applies to Thai \u2194 English. One shared microphone feeds both models. Each side has its own speech and " +
                            "translation model; the strict-language models ignore the other language."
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
            .heightIn(min = G1Dimens.RowHeight)
            .g1Pressable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = label,
            style = G1Type.RowLabel,
            color = G1Colors.TextPrimary,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = G1Type.RowValue,
            color = G1Colors.TextSecondary,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1.3f)
        )
    }
}

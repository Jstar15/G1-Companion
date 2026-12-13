package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * Text translation, rebuilt in the G1 theme: type (or paste) text, translate it offline with the NLLB
 * model already in the app, and speak the result. Same engine as the classic screen, new surface.
 */
@Composable
fun G1TextTranslateScreen(
    inputText: String,
    outputText: String,
    sourceCode: String,
    targetCode: String,
    sourceName: String,
    targetName: String,
    onPickSource: (String) -> Unit,
    onPickTarget: (String) -> Unit,
    isTranslating: Boolean,
    isInitialized: Boolean,
    isLoadingModel: Boolean = true,
    isSpeaking: Boolean,
    errorMessage: String?,
    onInputChange: (String) -> Unit,
    onTranslate: () -> Unit,
    onSwap: () -> Unit,
    onSpeak: () -> Unit,
    onBack: () -> Unit
) {
    var picking by remember { mutableStateOf<String?>(null) }
    if (picking != null) {
        val isSource = picking == "source"
        G1SingleSelectScreen(
            title = if (isSource) "From" else "To",
            options = nllbLanguageOptions().map { it.label },
            selected = if (isSource) sourceName else targetName,
            onSelect = { label ->
                nllbLanguageOptions().firstOrNull { it.label == label }?.let { option ->
                    if (isSource) onPickSource(option.code) else onPickTarget(option.code)
                }
                picking = null
            },
            onBack = { picking = null }
        )
        return
    }

    G1Theme {
        G1Scaffold(
            title = "Text Translate",
            onBack = onBack,
            actions = {
                Text(
                    text = "$sourceCode \u21C4 $targetCode",
                    style = G1Type.RowValue,
                    color = G1Colors.TextSecondary,
                    modifier = Modifier
                        .g1Pressable(onClick = onSwap)
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                )
            }
        ) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(Modifier.height(G1Dimens.GroupGap))

                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .g1Pressable { picking = "source" }
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = "From", style = G1Type.RowLabel, color = G1Colors.TextPrimary)
                        Text(text = sourceName, style = G1Type.RowValue, color = G1Colors.TextSecondary)
                    }
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(G1Colors.Divider)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .g1Pressable { picking = "target" }
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = "To", style = G1Type.RowLabel, color = G1Colors.TextPrimary)
                        Text(text = targetName, style = G1Type.RowValue, color = G1Colors.TextSecondary)
                    }
                }

                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp)
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        .padding(horizontal = 20.dp, vertical = 16.dp)
                ) {
                    Text(
                        text = "Text",
                        style = G1Type.RowValue,
                        color = G1Colors.TextSecondary
                    )
                    Spacer(Modifier.height(8.dp))
                    BasicTextField(
                        value = inputText,
                        onValueChange = onInputChange,
                        textStyle = G1Type.RowLabel.copy(color = G1Colors.TextPrimary),
                        cursorBrush = SolidColor(G1Colors.TextBright),
                        modifier = Modifier.fillMaxWidth(),
                        decorationBox = { inner ->
                            if (inputText.isEmpty()) {
                                Text(
                                    text = "Type or paste text to translate",
                                    style = G1Type.RowLabel,
                                    color = G1Colors.TextDim
                                )
                            }
                            inner()
                        }
                    )
                }

                G1SectionHeader("Result")
                if (outputText.isBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                            .padding(20.dp)
                    ) {
                        Text(
                            text = when {
                                !isInitialized && isLoadingModel -> "Loading the offline model\u2026"
                                !isInitialized -> "Translation model unavailable"
                                isTranslating -> "Translating\u2026"
                                else -> "Nothing translated yet."
                            },
                            style = G1Type.RowLabel,
                            color = G1Colors.TextSecondary
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                            .padding(horizontal = 20.dp, vertical = 16.dp)
                    ) {
                        Text(
                            text = outputText,
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = if (isSpeaking) "Stop speaking" else "Speak",
                                style = G1Type.RowValue,
                                color = G1Colors.Accent,
                                modifier = Modifier
                                    .g1Pressable(onClick = onSpeak)
                                    .padding(vertical = 4.dp, horizontal = 4.dp)
                            )
                        }
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    G1HelperText(errorMessage)
                } else {
                    G1HelperText("Runs entirely offline with the translation model on this phone.")
                }

                Spacer(Modifier.height(16.dp))
                G1PrimaryAction(
                    label = if (isTranslating) "Translating\u2026" else "Translate",
                    enabled = inputText.isNotBlank() && isInitialized && !isTranslating,
                    onClick = onTranslate
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

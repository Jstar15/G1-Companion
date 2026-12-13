package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * API Keys screen in the G1 theme: one card per provider, each with its own Save/Clear button.
 *
 * The buttons live inside their own card (not at the bottom of the page) so adding another provider
 * later is "one more card", and the button you press is unambiguously the key you are editing.
 */
@Composable
fun G1ApiKeysScreen(
    currentKey: String,
    onSave: (String) -> Unit,
    onBack: () -> Unit,
    deepSeekKey: String = "",
    onSaveDeepSeek: (String) -> Unit = {}
) {
    var draft by remember { mutableStateOf(currentKey) }
    var visible by remember { mutableStateOf(false) }
    var deepSeekDraft by remember { mutableStateOf(deepSeekKey) }
    var deepSeekVisible by remember { mutableStateOf(false) }

    G1Theme {
        G1Scaffold(title = "API Keys", onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(Modifier.height(G1Dimens.GroupGap))

                G1SectionHeader("OpenAI")
                ApiKeyCard(
                    title = "OpenAI API key",
                    description = "Used for Companion AI and cloud translation",
                    draft = draft,
                    onDraftChange = { draft = it },
                    visible = visible,
                    onToggleVisible = { visible = !visible },
                    // Enabled for an empty draft too: requiring text made it impossible to clear a
                    // stored key once one had been entered.
                    saveLabel = if (draft.isBlank()) "Clear OpenAI key" else "Save OpenAI key",
                    onSave = { onSave(draft.trim()) }
                )

                G1SectionHeader("DeepSeek")
                ApiKeyCard(
                    title = "DeepSeek API key",
                    description = "Only needed when the Translate Model or AI Model is deepseek-chat",
                    draft = deepSeekDraft,
                    onDraftChange = { deepSeekDraft = it },
                    visible = deepSeekVisible,
                    onToggleVisible = { deepSeekVisible = !deepSeekVisible },
                    saveLabel = if (deepSeekDraft.isBlank()) "Clear DeepSeek key" else "Save DeepSeek key",
                    onSave = { onSaveDeepSeek(deepSeekDraft.trim()) }
                )

                G1SectionHeader("Stored")
                G1Group {
                    StoredRow(label = "OpenAI key", value = currentKey)
                    G1GroupDivider()
                    StoredRow(label = "DeepSeek key", value = deepSeekKey)
                    G1GroupDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Stored on this device only",
                            style = G1Type.RowValue,
                            color = G1Colors.TextSecondary
                        )
                    }
                }

                G1HelperText("Keys are kept in the app's private preferences and never sent anywhere else.")
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** One provider card: title, what it is for, a masked field and its own save button. */
@Composable
private fun ApiKeyCard(
    title: String,
    description: String,
    draft: String,
    onDraftChange: (String) -> Unit,
    visible: Boolean,
    onToggleVisible: () -> Unit,
    saveLabel: String,
    onSave: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Text(
            text = title,
            style = G1Type.RowLabel,
            color = G1Colors.TextPrimary
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = description,
            style = G1Type.RowValue,
            color = G1Colors.TextSecondary
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(G1Colors.SurfaceAlt, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicTextField(
                value = draft,
                onValueChange = onDraftChange,
                singleLine = true,
                textStyle = G1Type.RowLabel.copy(color = G1Colors.TextPrimary),
                cursorBrush = SolidColor(G1Colors.TextBright),
                visualTransformation = if (visible) VisualTransformation.None
                else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (visible) "Hide" else "Show",
                style = G1Type.RowValue,
                color = G1Colors.TextSecondary,
                modifier = Modifier
                    .g1Pressable { onToggleVisible() }
                    .padding(start = 12.dp)
            )
        }
        Spacer(Modifier.height(12.dp))
        G1PrimaryAction(label = saveLabel, enabled = true, onClick = onSave)
    }
}

/** Masked "what is actually stored" row. */
@Composable
private fun StoredRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(G1Dimens.RowHeight)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = G1Type.RowLabel,
            color = G1Colors.TextPrimary,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = if (value.isBlank()) "Not set" else maskApiKey(value),
            style = G1Type.RowValue,
            color = if (value.isBlank()) G1Colors.TextDim else G1Colors.TextSecondary
        )
    }
}

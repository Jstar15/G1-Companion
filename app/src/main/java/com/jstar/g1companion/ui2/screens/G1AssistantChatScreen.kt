package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.components.G1ClearAction
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/** A single transcript line, decoupled from the view-model type so the screen stays previewable. */
data class G1ChatLine(val isUser: Boolean, val text: String)

/**
 * Companion AI chat, styled after the reference's assistant surface: user lines right-aligned in the
 * accent-tinted card, assistant lines left-aligned on the plain surface, `Engage`/`Stop` pinned at the
 * bottom, and the active model shown as a header action.
 */
@Composable
fun G1AssistantChatScreen(
    lines: List<G1ChatLine>,
    streamingText: String,
    statusText: String,
    isListening: Boolean,
    selectedModel: String,
    errorMessage: String? = null,
    teleprompterSpeedLabel: String = "1.0×",
    canSlowDown: Boolean = true,
    canSpeedUp: Boolean = true,
    onSlowDown: () -> Unit = {},
    onSpeedUp: () -> Unit = {},
    onOpenApiKeys: (() -> Unit)? = null,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onClear: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenSettings: () -> Unit = onOpenModels,

    onNewChat: () -> Unit = onClear,
    onBack: () -> Unit
) {
    val scrollState = rememberScrollState()

    LaunchedEffect(lines.size, lines.lastOrNull()?.text, streamingText) {
        scrollState.scrollTo(scrollState.maxValue)
    }

    G1Theme {
        G1Scaffold(
            title = "Companion AI",
            onBack = onBack,
            // Single header action, same as the other feature screens.
            actions = {
                HeaderAction(icon = "icon_settings", onClick = onOpenSettings)
            }
        ) { modifier ->
            Column(modifier = modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)
                ) {
                    if (lines.isEmpty() && streamingText.isEmpty()) {
                        Text(
                            text = statusText,
                            style = G1Type.RowLabel,
                            color = G1Colors.TextSecondary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 48.dp, start = 16.dp, end = 16.dp)
                        )
                    }
                    if (errorMessage != null) {
                        Text(
                            text = errorMessage,
                            style = G1Type.RowValue,
                            color = G1Colors.Alert,
                            modifier = Modifier
                                .fillMaxWidth()
                                .g1Pressable(enabled = onOpenApiKeys != null) {
                                    onOpenApiKeys?.invoke()
                                }
                                .background(
                                    G1Colors.Surface,
                                    RoundedCornerShape(G1Dimens.CardRadius)
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                    }
                    lines.forEach { line -> ChatBubble(line) }
                    if (streamingText.isNotEmpty()) {
                        ChatBubble(G1ChatLine(isUser = false, text = streamingText))
                    }
                    Spacer(Modifier.height(16.dp))
                }

                if (lines.isNotEmpty() && (isListening || streamingText.isNotEmpty())) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(
                                    if (streamingText.isNotEmpty()) G1Colors.Accent else G1Colors.TextSecondary,
                                    RoundedCornerShape(4.dp)
                                )
                        )
                        Text(
                            text = statusText,
                            style = G1Type.RowValue,
                            color = G1Colors.TextSecondary
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Teleprompter speed",
                        style = G1Type.RowValue,
                        color = G1Colors.TextSecondary
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SpeedStepButton(label = "−", enabled = canSlowDown, onClick = onSlowDown)
                        Text(
                            text = teleprompterSpeedLabel,
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.widthIn(min = 44.dp)
                        )
                        SpeedStepButton(label = "+", enabled = canSpeedUp, onClick = onSpeedUp)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    G1PrimaryAction(
                        label = if (isListening) "Stop" else "Engage",
                        modifier = Modifier.weight(1f),
                        onClick = { if (isListening) onStop() else onStart() }
                    )
                    // The trash button already starts the next conversation: the current one is
                    // archived to History, so a separate "New chat" button was redundant clutter.
                    G1ClearAction(enabled = lines.isNotEmpty() || streamingText.isNotEmpty(), onClick = onNewChat)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun ChatBubble(line: G1ChatLine) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (line.isUser) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 300.dp)
                .background(
                    if (line.isUser) G1Colors.SurfaceAlt else G1Colors.Surface,
                    RoundedCornerShape(G1Dimens.CardRadius)
                )
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                text = line.text,
                style = G1Type.RowLabel,
                color = G1Colors.TextPrimary
            )
        }
    }
}

/** 48 dp header tap target with a 24 dp glyph, used for the two actions on this screen. */
@Composable
private fun HeaderAction(icon: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .g1Pressable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        G1Icon(
            name = icon,
            modifier = Modifier.size(G1Dimens.HeaderIcon),
            tint = G1Colors.TextSecondary
        )
    }
}

@Composable
private fun SpeedStepButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(width = 36.dp, height = 32.dp)
            .background(G1Colors.SurfaceAlt, RoundedCornerShape(8.dp))
            .g1Pressable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = G1Type.RowLabel,
            color = if (enabled) G1Colors.TextPrimary else G1Colors.TextDim
        )
    }
}
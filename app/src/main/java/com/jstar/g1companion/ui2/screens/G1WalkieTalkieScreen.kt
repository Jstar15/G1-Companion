package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.service.MicLoopbackController
import com.jstar.g1companion.ui2.components.G1ClearAction
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1MicPill
import com.jstar.g1companion.ui2.components.G1Motion
import com.jstar.g1companion.ui2.components.G1MotionView
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type
import com.jstar.g1companion.viewmodel.WalkieTalkieController

/** Simultaneous two-person translation: independent mic/model per side with a left/right chat. */
@Composable
fun G1WalkieTalkieScreen(
    controller: WalkieTalkieController,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit
) {
    val listState = rememberLazyListState()
    val messages = controller.messages
    var showMicPicker by remember { mutableStateOf(false) }
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    val selectedMicLabel = G1MicSources.firstOrNull { it.first == controller.sharedMic.name }?.second ?: "Phone"
    if (showMicPicker) {
        G1SingleSelectScreen(
            title = "Voice Input",
            options = G1MicSources.map { it.second },
            selected = selectedMicLabel,
            onSelect = { label ->
                G1MicSources.firstOrNull { it.second == label }?.let { choice ->
                    MicLoopbackController.AudioSource.entries
                        .firstOrNull { it.name == choice.first }
                        ?.let { source -> controller.setMic(source) }
                }
                showMicPicker = false
            },
            onBack = { showMicPicker = false }
        )
        return
    }

    G1Theme {
        G1Scaffold(
            title = "Walkie Talkie",
            onBack = onBack,
            actionIcon = "icon_settings",
            actionDescription = "Walkie Talkie settings",
            onAction = onOpenSettings
        ) { modifier ->
            Column(modifier = modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    G1MicPill(
                        label = "Mic \u00b7 $selectedMicLabel",
                        onClick = { showMicPicker = true }
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SideCard(
                        side = controller.sideA,
                        liveText = controller.partialA,
                        error = controller.errorA,
                        modifier = Modifier.weight(1f)
                    )
                    SideCard(
                        side = controller.sideB,
                        liveText = controller.partialB,
                        error = controller.errorB,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(12.dp))
                if (messages.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        G1Icon(
                            name = "icon_mic",
                            modifier = Modifier.size(30.dp),
                            tint = G1Colors.TextDim
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = if (controller.isListening) "Listening on both sides\u2026" else
                                "Start listening when you're ready",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextSecondary,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "${languageName(controller.sideA.languageCode)} \u2194 " +
                                languageName(controller.sideB.languageCode),
                            style = G1Type.RowValue,
                            color = G1Colors.TextDim,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(messages, key = { it.id }) { message ->
                            MessageBubble(
                                message = message,
                                alignRight = message.side == 1,
                                onFlip = { controller.flipMessage(message.id) }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (controller.isListening) {
                        G1MotionView(G1Motion.Listening, Modifier.size(14.dp))
                        Spacer(Modifier.size(8.dp))
                    }
                    Text(
                        text = controller.status,
                        style = G1Type.RowValue,
                        color = G1Colors.TextSecondary
                    )
                }

                // Blocking problems (missing offline model, glasses not connected) are shown in the
                // same red banner style as Translate instead of only rewording the status line.
                controller.blockingError?.let { message ->
                    Text(
                        text = message,
                        style = G1Type.RowValue,
                        color = G1Colors.Alert,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }

                Spacer(Modifier.height(10.dp))
                Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        G1PrimaryAction(
                            label = if (controller.isListening) "Stop listening" else "Start listening",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (controller.isListening) controller.stop() else controller.start()
                            }
                        )
                        G1ClearAction(
                            enabled = controller.messages.isNotEmpty(),
                            onClick = { controller.clearMessages() }
                        )
                    }
                }
                G1HelperText(
                    "Shared ${micLabel(controller.sharedMic)} feeds both models. Tap any bubble to flip its side."
                )
                Spacer(Modifier.height(18.dp))
            }
        }
    }
}

@Composable
private fun SideCard(
    side: WalkieTalkieController.Side,
    liveText: String,
    error: String?,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(
            text = side.name,
            style = G1Type.RowValue,
            color = G1Colors.TextSecondary
        )
        Text(
            text = languageName(side.languageCode),
            style = G1Type.RowLabel,
            color = G1Colors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = side.asrModel,
            style = G1Type.MetricCaption,
            color = G1Colors.TextDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = side.translationModel,
            style = G1Type.MetricCaption,
            color = G1Colors.TextDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!error.isNullOrBlank()) {
            Text(
                text = error,
                style = G1Type.MetricCaption,
                color = G1Colors.Alert,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        } else if (liveText.isNotBlank()) {
            Text(
                text = liveText,
                style = G1Type.RowValue,
                color = G1Colors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MessageBubble(
    message: WalkieTalkieController.Message,
    alignRight: Boolean,
    onFlip: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (alignRight) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .clip(RoundedCornerShape(16.dp))
                .background(
                    if (alignRight) G1Colors.SurfaceAlt else G1Colors.Surface
                )
                .clickable(enabled = !message.isFlipping, onClick = onFlip)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${if (alignRight) "B" else "A"} \u00b7 ${languageName(message.languageCode)}",
                    style = G1Type.MetricCaption,
                    color = G1Colors.TextDim
                )
                Text(
                    text = if (message.isFlipping) "Flipping\u2026" else "\u21c4",
                    style = G1Type.MetricCaption,
                    color = G1Colors.TextDim
                )
            }
            if (message.original.isNotBlank() && message.original != message.translated) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = message.original,
                    style = G1Type.RowValue,
                    color = G1Colors.TextSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = message.translated,
                style = G1Type.RowLabel,
                color = if (message.isFlipping) G1Colors.TextSecondary else G1Colors.TextPrimary
            )
        }
    }
}

private fun languageName(code: String): String {
    val locale = java.util.Locale.forLanguageTag(code)
    val name = locale.getDisplayLanguage(java.util.Locale.ENGLISH)
    return if (name.isBlank() || name.equals(code, true)) code.uppercase() else
        name.replaceFirstChar { it.uppercase() }
}

private fun micLabel(source: MicLoopbackController.AudioSource): String = when (source) {
    MicLoopbackController.AudioSource.PHONE -> "Phone mic"
    MicLoopbackController.AudioSource.GLASSES -> "Glasses mic"
    MicLoopbackController.AudioSource.BLUETOOTH -> "Bluetooth mic"
    MicLoopbackController.AudioSource.MIXED -> "Mixed mics"
}

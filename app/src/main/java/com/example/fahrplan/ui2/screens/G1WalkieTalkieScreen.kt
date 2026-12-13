package com.example.fahrplan.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.fahrplan.controller.MicLoopbackController
import com.example.fahrplan.ui2.components.G1HelperText
import com.example.fahrplan.ui2.components.G1Icon
import com.example.fahrplan.ui2.components.G1Motion
import com.example.fahrplan.ui2.components.G1MotionView
import com.example.fahrplan.ui2.components.G1Scaffold
import com.example.fahrplan.ui2.components.g1Pressable
import com.example.fahrplan.ui2.theme.G1Colors
import com.example.fahrplan.ui2.theme.G1Dimens
import com.example.fahrplan.ui2.theme.G1Theme
import com.example.fahrplan.ui2.theme.G1Type
import com.example.fahrplan.viewmodel.SettingsViewModel
import com.example.fahrplan.viewmodel.WalkieTalkieController

/** Two-speaker walkie-talkie translator: left/right chat plus a hold-to-talk pad for each side. */
@Composable
fun G1WalkieTalkieScreen(
    controller: WalkieTalkieController,
    settings: SettingsViewModel,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit
) {
    val listState = rememberLazyListState()
    val messages = controller.messages
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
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
                Spacer(Modifier.height(G1Dimens.GroupGap))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SideChip(
                        side = controller.sideA,
                        active = controller.activeSideId == 0,
                        modifier = Modifier.weight(1f)
                    )
                    SideChip(
                        side = controller.sideB,
                        active = controller.activeSideId == 1,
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
                            text = "Hold a side to talk",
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
                        items(messages, key = { "${it.side}-${it.id}" }) { message ->
                            MessageBubble(
                                message = message,
                                alignRight = message.side == 1
                            )
                        }
                    }
                }

                if (controller.partialTranscript.isNotBlank()) {
                    Text(
                        text = controller.partialTranscript,
                        style = G1Type.RowValue.copy(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic),
                        color = G1Colors.TextDim,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                    )
                }
                Text(
                    text = controller.status,
                    style = G1Type.RowValue,
                    color = G1Colors.TextSecondary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TalkButton(
                        label = "A \u00b7 ${languageName(controller.sideA.languageCode)}",
                        active = controller.activeSideId == 0,
                        tint = G1Colors.Accent,
                        modifier = Modifier.weight(1f),
                        onPress = { controller.start(0) },
                        onRelease = { controller.stop() }
                    )
                    TalkButton(
                        label = "B \u00b7 ${languageName(controller.sideB.languageCode)}",
                        active = controller.activeSideId == 1,
                        tint = G1Colors.Highlight,
                        modifier = Modifier.weight(1f),
                        onPress = { controller.start(1) },
                        onRelease = { controller.stop() }
                    )
                }
                G1HelperText(
                    "Hold either side to talk. Glasses show the live translation; both sides stay " +
                        "in this chat. Model: ${settings.whisperModelLabel()}"
                )
                Spacer(Modifier.height(18.dp))
            }
        }
    }
}

@Composable
private fun SideChip(
    side: WalkieTalkieController.Side,
    active: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(
                if (active) G1Colors.SurfaceAlt else G1Colors.Surface,
                RoundedCornerShape(G1Dimens.CardRadius)
            )
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = side.name,
                style = G1Type.RowValue,
                color = if (active) G1Colors.TextPrimary else G1Colors.TextSecondary
            )
            Spacer(Modifier.weight(1f))
            if (active) {
                G1MotionView(G1Motion.Listening, Modifier.size(14.dp))
            }
        }
        Text(
            text = languageName(side.languageCode),
            style = G1Type.RowLabel,
            color = G1Colors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = micLabel(side.mic),
            style = G1Type.MetricCaption,
            color = G1Colors.TextDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MessageBubble(
    message: WalkieTalkieController.Message,
    alignRight: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (alignRight) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .background(
                    if (alignRight) G1Colors.SurfaceAlt else G1Colors.Surface,
                    RoundedCornerShape(16.dp)
                )
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                text = "${if (alignRight) "B" else "A"} \u00b7 ${languageName(message.languageCode)}",
                style = G1Type.MetricCaption,
                color = G1Colors.TextDim
            )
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
                color = G1Colors.TextPrimary
            )
        }
    }
}

@Composable
private fun TalkButton(
    label: String,
    active: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
    onPress: () -> Unit,
    onRelease: () -> Unit
) {
    Column(
        modifier = modifier
            .pointerInput(active) {
                detectTapGestures(
                    onPress = {
                        if (!active) onPress()
                        tryAwaitRelease()
                        onRelease()
                    }
                )
            }
            .background(
                if (active) tint.copy(alpha = 0.22f) else G1Colors.Surface,
                RoundedCornerShape(18.dp)
            )
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .background(if (active) tint else G1Colors.SurfaceAlt, RoundedCornerShape(50)),
            contentAlignment = Alignment.Center
        ) {
            G1Icon(
                name = if (active) "icon_pause" else "icon_mic",
                modifier = Modifier.size(20.dp),
                tint = if (active) G1Colors.Background else tint
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            style = G1Type.RowValue,
            color = if (active) G1Colors.TextPrimary else G1Colors.TextSecondary
        )
        Text(
            text = if (active) "Listening\u2026" else "Hold to talk",
            style = G1Type.MetricCaption,
            color = G1Colors.TextDim
        )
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
}

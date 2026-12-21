package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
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
import androidx.compose.foundation.gestures.animateScrollBy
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
    LaunchedEffect(Unit) { controller.refreshDetector() }
    // Scroll to the very END of the newest bubble, not just its top edge, so a long translation is
    // fully readable. Re-runs when the last bubble's text changes (e.g. after a flip).
    LaunchedEffect(messages.size, messages.lastOrNull()?.translated, messages.lastOrNull()?.original) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
            listState.animateScrollBy(100_000f) // clamps at the end of the list
        }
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
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    G1MicPill(
                        label = "Mic \u00b7 $selectedMicLabel",
                        onClick = { showMicPicker = true }
                    )
                    G1ClearAction(
                        enabled = controller.messages.isNotEmpty(),
                        onClick = { controller.clearMessages() }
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
                            text = if (controller.isListening && controller.isPreparing)
                                "Loading speech models\u2026 hold on, not listening yet"
                            else if (controller.isListening) "Ready \u2014 listening" else
                                "Tap a button below to start",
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
                    if (controller.isListening && controller.isPreparing) {
                        androidx.compose.material3.CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            color = G1Colors.Accent,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.size(8.dp))
                    } else if (controller.isListening) {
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

                Spacer(Modifier.height(8.dp))
                ListenModeSelector(
                    mode = controller.listenMode,
                    leftCode = controller.sideA.languageCode,
                    rightCode = controller.sideB.languageCode,
                    isListening = controller.isListening,
                    isPreparing = controller.isPreparing,
                    isDetecting = controller.detectingLanguage,
                    onSelect = { mode ->
                        // The mode buttons are the start controls: tap to listen, tap the active
                        // one again to stop, tap another to switch language without stopping.
                        if (controller.isListening && mode == controller.listenMode) {
                            controller.stop()
                        } else {
                            controller.selectListenMode(mode)
                            if (!controller.isListening) controller.start()
                        }
                    }
                )
                if (controller.listenMode == WalkieTalkieController.ListenMode.AUTO && !controller.detectorReady) {
                    Text(
                        text = "Install the Spoken Language Detector on the Models page for accurate Auto mode.",
                        style = G1Type.MetricCaption,
                        color = G1Colors.TextDim,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 4.dp)
                    )
                }
                G1HelperText(
                    (if (controller.isListening) "Tap the active button to stop. " else
                        "Tap a button to start listening. ") +
                        "Shared ${micLabel(controller.sharedMic)} feeds both models. Tap any bubble to flip its side."
                )
                Spacer(Modifier.height(18.dp))
            }
        }
    }
}

/**
 * Three circular mode buttons: left language, Auto (centre, larger) and right language.
 * These are also the start controls: tapping one starts listening in that mode (Auto uses the
 * acoustic language classifier, a language button pins listening to that side only); tapping the
 * active one again stops.
 */
@Composable
private fun ListenModeSelector(
    mode: WalkieTalkieController.ListenMode,
    leftCode: String,
    rightCode: String,
    isListening: Boolean,
    isPreparing: Boolean,
    isDetecting: Boolean,
    onSelect: (WalkieTalkieController.ListenMode) -> Unit
) {
    val auto = WalkieTalkieController.ListenMode.AUTO
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(26.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ModeCircle(
            size = 58.dp,
            selected = isListening && mode == WalkieTalkieController.ListenMode.SIDE_A,
            label = if (isListening && isPreparing && mode == WalkieTalkieController.ListenMode.SIDE_A) "Loading\u2026" else languageName(leftCode),
            loading = isListening && isPreparing && mode == WalkieTalkieController.ListenMode.SIDE_A,
            description = "Listen for ${languageName(leftCode)} only",
            onClick = {
                onSelect(WalkieTalkieController.ListenMode.SIDE_A)
            }
        ) { tint ->
            Text(
                text = leftCode.take(2).uppercase(),
                color = tint,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        }
        ModeCircle(
            size = 84.dp,
            selected = isListening && mode == auto,
            label = if (isListening && isPreparing && mode == auto) "Loading\u2026"
            else if (isDetecting) "Detecting\u2026" else "Auto",
            loading = isListening && isPreparing && mode == auto,
            description = "Auto-detect the spoken language",
            pulse = isListening && !isPreparing,
            busy = isDetecting,
            onClick = { onSelect(auto) }
        ) { tint ->
            Icon(
                imageVector = if (isDetecting) Icons.Rounded.GraphicEq else Icons.Rounded.Mic,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(34.dp)
            )
        }
        ModeCircle(
            size = 58.dp,
            selected = isListening && mode == WalkieTalkieController.ListenMode.SIDE_B,
            label = if (isListening && isPreparing && mode == WalkieTalkieController.ListenMode.SIDE_B) "Loading\u2026" else languageName(rightCode),
            loading = isListening && isPreparing && mode == WalkieTalkieController.ListenMode.SIDE_B,
            description = "Listen for ${languageName(rightCode)} only",
            onClick = {
                onSelect(WalkieTalkieController.ListenMode.SIDE_B)
            }
        ) { tint ->
            Text(
                text = rightCode.take(2).uppercase(),
                color = tint,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun ModeCircle(
    size: androidx.compose.ui.unit.Dp,
    selected: Boolean,
    label: String,
    description: String,
    onClick: () -> Unit,
    pulse: Boolean = false,
    busy: Boolean = false,
    loading: Boolean = false,
    content: @Composable (Color) -> Unit
) {
    val scale by animateFloatAsState(if (selected) 1f else 0.92f, tween(180), label = "modeScale")
    val glow by rememberInfiniteTransition(label = "modeGlow").animateFloat(
        initialValue = 0.15f,
        targetValue = if (busy) 0.6f else 0.35f,
        animationSpec = infiniteRepeatable(
            tween(if (busy) 600 else 1400, easing = LinearEasing),
            RepeatMode.Reverse
        ),
        label = "modeGlowAlpha"
    )
    val tint = if (selected) G1Colors.Accent else G1Colors.TextSecondary
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(size + 14.dp)) {
            if (loading) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(size + 10.dp),
                    color = G1Colors.Accent,
                    strokeWidth = 3.dp
                )
            }
            if (selected && (pulse || busy)) {
                Box(
                    modifier = Modifier
                        .size(size + 12.dp)
                        .alpha(glow)
                        .background(G1Colors.Accent.copy(alpha = 0.5f), CircleShape)
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(size)
                    .scale(scale)
                    .clip(CircleShape)
                    .semantics { contentDescription = description }
                    .background(if (selected) G1Colors.SurfaceAlt else G1Colors.Surface)
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) G1Colors.Accent else G1Colors.Divider,
                        shape = CircleShape
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onClick
                    )
            ) { content(tint) }
        }
        Text(
            text = label,
            style = G1Type.MetricCaption,
            color = if (selected) G1Colors.TextPrimary else G1Colors.TextDim,
            maxLines = 1,
            modifier = Modifier.padding(top = 2.dp)
        )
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

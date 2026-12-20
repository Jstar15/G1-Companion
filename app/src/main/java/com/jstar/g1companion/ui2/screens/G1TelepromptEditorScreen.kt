package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.data.TelepromptLayout
import com.jstar.g1companion.ui2.data.TelepromptMode
import com.jstar.g1companion.ui2.data.TelepromptScript
import com.jstar.g1companion.ui2.data.TelepromptSettings
import com.jstar.g1companion.ui2.data.TelepromptText
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Teleprompt Reader & Editor, rebuilt for visual + behavioural parity with the official Even
 * Realities G1 app (`04_script_view.png`, `06_running_auto.png`, `09_paused.png`,
 * `10_width_mid.png`, `11_running_manual.png`, `12_running_ai.png`, `13_edit_mode.png`):
 *
 * - **Reader / Active view:** dark rounded card with title + timestamp, 5-line highlighted lens
 *   viewport band (bright active lines, dimmed lines outside), live `|↔|` width slider narrowing
 *   and centering the column, `Continue from Last View` link, and mode-accurate bottom buttons:
 *   - Idle: `Settings` + `Start`
 *   - Auto / AI running: `Pause` / `Play` + `End`
 *   - Manual running: full-width `End`
 * - **Edit view (tap text or New):** `<`, Undo, Redo, `Done`, editable title + body.
 */
@Composable
fun G1TelepromptEditorScreen(
    script: TelepromptScript?,
    startInEditMode: Boolean = false,
    settings: TelepromptSettings,
    isRunning: Boolean,
    isPaused: Boolean,
    isConnected: Boolean,
    activeLineIndex: Int,
    savedLastLineIndex: Int,
    countdown: Int = 0,
    onSave: (title: String, body: String) -> Unit,
    onBodyChange: (String) -> Unit = {},
    onWidthChange: (Float) -> Unit,
    onActiveLineScrolled: (newLine: Int, isScrolling: Boolean) -> Unit,
    onContinueFromLastView: () -> Unit,
    onStart: (String) -> Unit,
    onTogglePause: () -> Unit,
    onStop: () -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit
) {
    var titleText by remember(script?.id) {
        mutableStateOf(script?.title.orEmpty())
    }
    var body by remember(script?.id) {
        mutableStateOf(script?.body.orEmpty())
    }
    var isEditing by remember(script?.id, startInEditMode) {
        mutableStateOf(startInEditMode || script == null)
    }

    // Lightweight undo/redo stack for Edit mode (matching 13_edit_mode.png)
    val undoStack = remember(script?.id) { mutableStateListOf<String>() }
    val redoStack = remember(script?.id) { mutableStateListOf<String>() }

    val wrappedLines = remember(body, settings.charsPerLine) {
        TelepromptLayout.wrapLines(body, settings.charsPerLine)
    }
    val dateFormatter = remember { SimpleDateFormat("M/d/yyyy HH:mm", Locale.US) }
    val dateLabel = remember(script?.updatedAtMillis) {
        dateFormatter.format(Date(script?.updatedAtMillis ?: System.currentTimeMillis()))
    }
    val resolvedTitle = titleText.trim().ifBlank { TelepromptText.titleFrom(body) }

    if (isEditing && !isRunning) {
        G1Theme {
            G1Scaffold(
                title = "",
                onBack = {
                    if (body.isNotBlank()) {
                        onSave(resolvedTitle, body)
                    }
                    if (script == null && body.isBlank()) {
                        onBack()
                    } else {
                        isEditing = false
                    }
                },
                actions = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        Text(
                            text = "Undo",
                            style = G1Type.RowValue,
                            color = if (undoStack.isNotEmpty()) G1Colors.TextPrimary else G1Colors.TextDim,
                            modifier = Modifier
                                .g1Pressable(enabled = undoStack.isNotEmpty()) {
                                    val prev = undoStack.removeAt(undoStack.lastIndex)
                                    redoStack.add(body)
                                    body = prev
                                    onBodyChange(prev)
                                }
                                .padding(horizontal = 6.dp, vertical = 10.dp)
                        )
                        Text(
                            text = "Redo",
                            style = G1Type.RowValue,
                            color = if (redoStack.isNotEmpty()) G1Colors.TextPrimary else G1Colors.TextDim,
                            modifier = Modifier
                                .g1Pressable(enabled = redoStack.isNotEmpty()) {
                                    val next = redoStack.removeAt(redoStack.lastIndex)
                                    undoStack.add(body)
                                    body = next
                                    onBodyChange(next)
                                }
                                .padding(horizontal = 6.dp, vertical = 10.dp)
                        )
                        Text(
                            text = "Done",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary,
                            modifier = Modifier
                                .g1Pressable {
                                    if (body.isNotBlank()) {
                                        onSave(resolvedTitle, body)
                                        isEditing = false
                                    } else {
                                        onBack()
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 10.dp)
                        )
                    }
                }
            ) { modifier ->
                Column(
                    modifier = modifier
                        .fillMaxSize()
                        .padding(top = 8.dp, bottom = 16.dp)
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        .padding(20.dp)
                ) {
                    BasicTextField(
                        value = titleText,
                        onValueChange = { titleText = it },
                        singleLine = true,
                        textStyle = G1Type.PageTitle.copy(color = G1Colors.TextPrimary),
                        cursorBrush = SolidColor(G1Colors.TextBright),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth(),
                        decorationBox = { inner ->
                            if (titleText.isEmpty()) {
                                Text(
                                    text = "Title",
                                    style = G1Type.PageTitle,
                                    color = G1Colors.TextDim
                                )
                            }
                            inner()
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(text = dateLabel, style = G1Type.RowValue, color = G1Colors.TextSecondary)
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(color = G1Colors.Divider)
                    Spacer(Modifier.height(14.dp))
                    BasicTextField(
                        value = body,
                        onValueChange = { next ->
                            if (next != body) {
                                if (undoStack.size >= 40) undoStack.removeAt(0)
                                undoStack.add(body)
                                redoStack.clear()
                                body = next
                                onBodyChange(next)
                            }
                        },
                        textStyle = G1Type.RowLabel.copy(
                            color = G1Colors.TextPrimary,
                            lineHeight = 28.sp
                        ),
                        cursorBrush = SolidColor(G1Colors.TextBright),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        decorationBox = { inner ->
                            if (body.isEmpty()) {
                                Text(
                                    text = "Write the script\u2026",
                                    style = G1Type.RowLabel,
                                    color = G1Colors.TextDim
                                )
                            }
                            inner()
                        }
                    )
                }
            }
        }
        return
    }

    // ---- Reader / Active Teleprompt View ---------------------------------------------------------
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = activeLineIndex.coerceIn(0, (wrappedLines.size - 1).coerceAtLeast(0))
    )
    val uiScope = rememberCoroutineScope()
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    var userTouchedScroll by remember { mutableStateOf(false) }

    LaunchedEffect(isDragged) {
        if (isDragged) userTouchedScroll = true
    }

    // Keep list synced when Auto / AI / TouchBar / Continue-from-Last-View moves activeLineIndex,
    // without ever fighting an active user finger drag or fling deceleration.
    LaunchedEffect(activeLineIndex, wrappedLines.size) {
        val target = activeLineIndex.coerceIn(0, (wrappedLines.size - 1).coerceAtLeast(0))
        if (listState.firstVisibleItemIndex != target &&
            !isDragged &&
            !listState.isScrollInProgress &&
            !userTouchedScroll
        ) {
            runCatching { listState.animateScrollToItem(target) }
        }
    }

    // Report ONLY real user finger drags/flings back to the teleprompter controller, including
    // a final settled callback (isScrolling=false) so fast flings skip intermediate frames and
    // always land cleanly on the destination line.
    LaunchedEffect(listState) {
        snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                isDragged || (userTouchedScroll && listState.isScrollInProgress),
                listState.isScrollInProgress
            )
        }
            .distinctUntilChanged()
            .collect { (firstVisible, fromUser, inProgress) ->
                if (fromUser) {
                    onActiveLineScrolled(firstVisible, true)
                } else if (userTouchedScroll && !inProgress && !isDragged) {
                    userTouchedScroll = false
                    onActiveLineScrolled(firstVisible, false)
                }
            }
    }

    val starting = countdown > 0
    val canStart = isConnected && body.isNotBlank()
    val lineHeightDp = 34.dp
    val bandHeightDp = lineHeightDp * TelepromptLayout.VISIBLE_LENS_LINES

    G1Theme {
        G1Scaffold(
            title = "Teleprompt",
            onBack = {
                if (isRunning) onStop()
                val edited = script == null || body != script.body || resolvedTitle != script.title
                if (edited && body.isNotBlank()) onSave(resolvedTitle, body)
                onBack()
            }
        ) { modifier ->
            Column(modifier = modifier.fillMaxSize()) {
                Spacer(Modifier.height(6.dp))

                // Main rounded teleprompter card matching 04_script_view.png / 06_running_auto.png
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                ) {
                    // Header inside card (title + date)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 14.dp)
                            .clickable(
                                enabled = !isRunning && !starting,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { isEditing = true }
                    ) {
                        Text(
                            text = resolvedTitle,
                            style = G1Type.PageTitle,
                            color = G1Colors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = dateLabel,
                            style = G1Type.RowValue,
                            color = G1Colors.TextDim
                        )
                    }

                    // Scrollable reading viewport with 5-line darker lens highlight band
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        val extraSidePadding = ((1f - settings.widthFraction) * maxWidth.value * 0.42f)
                            .coerceAtLeast(0f).dp
                        val contentHorizPad = 20.dp + extraSidePadding

                        // 5-line active lens highlight band anchored at top of reading area
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(bandHeightDp)
                                .background(Color.Black.copy(alpha = 0.24f))
                        )

                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(
                                start = contentHorizPad,
                                end = contentHorizPad,
                                top = 6.dp,
                                bottom = (maxHeight - lineHeightDp).coerceAtLeast(0.dp)
                            ),
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(
                                    enabled = !isRunning && !starting,
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { isEditing = true }
                        ) {
                            itemsIndexed(wrappedLines) { idx, line ->
                                val inLensWindow = idx in activeLineIndex until (activeLineIndex + TelepromptLayout.VISIBLE_LENS_LINES)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(lineHeightDp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Text(
                                        text = line.ifEmpty { " " },
                                        style = G1Type.RowLabel.copy(lineHeight = 26.sp),
                                        color = if (inLensWindow) G1Colors.TextPrimary else G1Colors.TextDim,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (starting) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.55f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "$countdown",
                                    style = G1Type.Clock,
                                    color = G1Colors.TextBright
                                )
                            }
                        }
                    }

                    // Width slider pinned inside the bottom of the card when idle (04_script_view.png)
                    if (!isRunning && !starting) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            G1Icon("icon_teleprompt_width", Modifier.size(22.dp), G1Colors.TextPrimary)
                            Spacer(Modifier.width(12.dp))
                            G1ThinSlider(
                                value = settings.widthFraction,
                                onValueChange = onWidthChange,
                                valueRange = TelepromptLayout.MIN_WIDTH_FRACTION..1.0f,
                                thumbFillColor = G1Colors.Surface,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // Below card: Continue from Last View link / status + bottom action bar
                if (!isRunning && !starting) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        if (savedLastLineIndex > 0 && savedLastLineIndex < wrappedLines.size) {
                            Text(
                                text = "Continue from Last View",
                                style = G1Type.RowValue.copy(textDecoration = TextDecoration.Underline),
                                color = G1Colors.TextPrimary,
                                modifier = Modifier.g1Pressable {
                                    onContinueFromLastView()
                                    uiScope.launch {
                                        runCatching { listState.animateScrollToItem(savedLastLineIndex) }
                                    }
                                }
                            )
                        } else if (!isConnected) {
                            Text(
                                text = "Connect glasses to start",
                                style = G1Type.RowValue,
                                color = G1Colors.TextSecondary
                            )
                        } else {
                            Text(
                                text = "Tap text to edit",
                                style = G1Type.RowValue,
                                color = G1Colors.TextDim
                            )
                        }
                        Text(
                            text = "${settings.mode.name} · ${TelepromptLayout.progressPercent(activeLineIndex, wrappedLines.size)}%",
                            style = G1Type.MetricCaption,
                            color = G1Colors.TextSecondary
                        )
                    }
                } else {
                    Spacer(Modifier.height(14.dp))
                }

                // Bottom action bar — exact match to 04, 06, 09, 11, 12 reference screenshots
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)
                ) {
                    when {
                        !isRunning && !starting -> {
                            ReaderActionButton(
                                label = "Settings",
                                icon = "icon_filter",
                                modifier = Modifier.weight(1f),
                                onClick = onOpenSettings
                            )
                            ReaderActionButton(
                                label = "Start",
                                icon = "icon_play",
                                enabled = canStart,
                                modifier = Modifier.weight(1f),
                                onClick = { onStart(body) }
                            )
                        }
                        starting -> {
                            ReaderActionButton(
                                label = "End",
                                icon = "icon_close",
                                modifier = Modifier.weight(1f),
                                onClick = onStop
                            )
                        }
                        settings.mode == TelepromptMode.Manual -> {
                            ReaderActionButton(
                                label = "End",
                                icon = "icon_close",
                                modifier = Modifier.weight(1f),
                                onClick = onStop
                            )
                        }
                        else -> {
                            // Auto & AI modes: Pause/Play on left, End on right
                            ReaderActionButton(
                                label = if (isPaused) "Play" else "Pause",
                                icon = if (isPaused) "icon_play" else "icon_pause",
                                modifier = Modifier.weight(1f),
                                onClick = onTogglePause
                            )
                            ReaderActionButton(
                                label = "End",
                                icon = "icon_close",
                                modifier = Modifier.weight(1f),
                                onClick = onStop
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderActionButton(
    label: String,
    icon: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val contentColor = if (enabled) G1Colors.TextPrimary else G1Colors.TextDim
    Box(
        modifier = modifier
            .height(54.dp)
            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.ButtonRadius))
            .g1Pressable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            G1Icon(name = icon, modifier = Modifier.size(20.dp), tint = contentColor)
            Text(text = label, style = G1Type.RowLabel, color = contentColor)
        }
    }
}

/**
 * Minimalist 2 dp track + hollow ring thumb slider matching the official Even Realities G1 app
 * (`04_script_view.png` width slider and `05_settings.png` speed slider).
 */
@Composable
internal fun G1ThinSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    thumbFillColor: Color = G1Colors.Surface,
    modifier: Modifier = Modifier
) {
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-4f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val latestOnChange by rememberUpdatedState(onValueChange)

    Canvas(
        modifier = modifier
            .height(34.dp)
            .pointerInput(valueRange) {
                detectTapGestures { offset ->
                    val thumbR = 8.dp.toPx()
                    val usable = (size.width - thumbR * 2f).coerceAtLeast(1f)
                    val f = ((offset.x - thumbR) / usable).coerceIn(0f, 1f)
                    latestOnChange(valueRange.start + f * span)
                }
            }
            .pointerInput(valueRange) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val thumbR = 8.dp.toPx()
                    val usable = (size.width - thumbR * 2f).coerceAtLeast(1f)
                    val f = ((change.position.x - thumbR) / usable).coerceIn(0f, 1f)
                    latestOnChange(valueRange.start + f * span)
                }
            }
    ) {
        val thumbRadius = 7.5.dp.toPx()
        val strokeW = 2.dp.toPx()
        val cy = size.height / 2f
        val startX = thumbRadius
        val endX = (size.width - thumbRadius).coerceAtLeast(startX)
        val thumbX = startX + fraction * (endX - startX)

        drawLine(
            color = G1Colors.Divider,
            start = Offset(startX, cy),
            end = Offset(endX, cy),
            strokeWidth = strokeW,
            cap = StrokeCap.Round
        )
        drawLine(
            color = G1Colors.TextSecondary,
            start = Offset(startX, cy),
            end = Offset(thumbX, cy),
            strokeWidth = strokeW,
            cap = StrokeCap.Round
        )
        drawCircle(
            color = thumbFillColor,
            radius = thumbRadius,
            center = Offset(thumbX, cy)
        )
        drawCircle(
            color = G1Colors.TextBright,
            radius = thumbRadius,
            center = Offset(thumbX, cy),
            style = Stroke(width = strokeW)
        )
    }
}

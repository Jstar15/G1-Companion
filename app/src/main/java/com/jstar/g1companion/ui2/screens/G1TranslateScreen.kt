package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import com.jstar.g1companion.translator.TranslatedPhrase
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1MicPill
import com.jstar.g1companion.ui2.components.G1Motion
import com.jstar.g1companion.ui2.components.G1MotionView
import com.jstar.g1companion.ui2.components.G1ClearAction
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1Wheel
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * Translate, rebuilt against `docs/ui-reference/06-translate.png` + `probe/picker_left.png`.
 *
 * Layout: usage card language pair card (two wheels that open in place) full-width Engage.
 * Selecting a language is positional: the row at the centre of each wheel is the selection.
 */
@Composable
fun G1TranslateScreen(
    sourceLanguageName: String,
    targetLanguageName: String,
    sourceLanguageCode: String,
    targetLanguageCode: String,
    sourceLanguageNames: List<String>,
    targetLanguageNames: List<String>,
    monthlyMinutes: Long,
    totalMinutes: Long,
    isListening: Boolean,
    isStarting: Boolean,
    phrases: List<com.jstar.g1companion.translator.TranslatedPhrase>,
    partialTranscript: String = "",
    isSpeaking: Boolean = false,
    onSpeak: (com.jstar.g1companion.translator.TranslatedPhrase) -> Unit = {},
    errorMessage: String? = null,
    micLabel: String = "",
    onOpenMic: (() -> Unit)? = null,
    onOpenLanguagePacks: (() -> Unit)? = null,
    onSelectSource: (String) -> Unit,
    onSelectTarget: (String) -> Unit,
    onSwap: () -> Unit,
    onEngage: () -> Unit,
    onStop: () -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
    canSwapSource: Boolean = true,
    onOpenTranslationSettings: (() -> Unit)? = null
) {
    var wheelsOpen by remember { mutableStateOf(false) }
    val sourceIndex = sourceLanguageNames.indexOf(sourceLanguageName).coerceAtLeast(0)
    val targetIndex = targetLanguageNames.indexOf(targetLanguageName).coerceAtLeast(0)

    G1Theme {
        G1Scaffold(
            title = "Translate",
            onBack = onBack,
            actionIcon = "icon_trans",
            onAction = onOpenTranslationSettings
        ) { modifier ->
            Column(modifier = modifier.fillMaxSize()) {
            Column(modifier = Modifier.weight(1f)) {
                if (micLabel.isNotBlank()) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        G1MicPill(
                            label = "Mic \u00b7 $micLabel",
                            onClick = onOpenMic
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }
 // Usage card
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        .padding(vertical = 22.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    UsageMetric("$monthlyMinutes min", "Monthly Usage")
                    UsageMetric("$totalMinutes min", "Total Usage")
                }

                Spacer(Modifier.height(16.dp))

                Spacer(Modifier.height(16.dp))

                if (isListening || phrases.isNotEmpty()) {
                    TranscriptPanel(
                        phrases = phrases,
                        partialTranscript = partialTranscript,
                        isListening = isListening,
                        sourceLabel = sourceLanguageCode.uppercase(),
                        targetLabel = targetLanguageCode.uppercase(),
                        isSpeaking = isSpeaking,
                        onSpeak = onSpeak,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
 // Language pair + wheels
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        .padding(vertical = 20.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .g1Pressable { wheelsOpen = !wheelsOpen },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = sourceLanguageCode.uppercase(),
                                style = G1Type.Code,
                                color = G1Colors.TextPrimary
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .g1Pressable(enabled = canSwapSource, onClick = onSwap),
                            contentAlignment = Alignment.Center
                        ) {
                            SwapGlyph(
                                tint = if (canSwapSource) G1Colors.TextSecondary else G1Colors.TextDim
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .g1Pressable { wheelsOpen = !wheelsOpen },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = targetLanguageCode.uppercase(),
                                style = G1Type.Code,
                                color = G1Colors.TextPrimary
                            )
                        }
                    }

                    if (wheelsOpen) {
                        Spacer(Modifier.height(12.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            G1Wheel(
                                items = sourceLanguageNames,
                                selectedIndex = sourceIndex,
                                onSelected = { onSelectSource(sourceLanguageNames[it]) },
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            G1Wheel(
                                items = targetLanguageNames,
                                selectedIndex = targetIndex,
                                onSelected = { onSelectTarget(targetLanguageNames[it]) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Column(modifier = Modifier.padding(top = 12.dp, bottom = 24.dp)) {
                    if (errorMessage != null) {
                        Text(
                            text = errorMessage,
                            style = G1Type.RowValue,
                            color = G1Colors.Alert,
                            modifier = Modifier
                                .fillMaxWidth()
                                .g1Pressable(enabled = onOpenLanguagePacks != null) {
                                    onOpenLanguagePacks?.invoke()
                                }
                                .background(
                                    G1Colors.Surface,
                                    RoundedCornerShape(G1Dimens.CardRadius)
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        G1PrimaryAction(
                            label = when {
                                isStarting -> "Starting\u2026"
                                isListening -> "Stop"
                                else -> "Engage"
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !isStarting,
                            onClick = { if (isListening) onStop() else onEngage() }
                        )
                        G1ClearAction(onClick = onClear)
                    }
                }
            }
        }
    }
}

@Composable
private fun TranscriptPanel(
    phrases: List<TranslatedPhrase>,
    partialTranscript: String,
    isListening: Boolean,
    sourceLabel: String,
    targetLabel: String,
    isSpeaking: Boolean,
    onSpeak: (TranslatedPhrase) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val lastId = phrases.lastOrNull()?.id
    val lastText = phrases.lastOrNull()?.translatedText
    LaunchedEffect(lastId, lastText, partialTranscript, isListening) {
        if (phrases.isNotEmpty() || partialTranscript.isNotBlank()) {
            // Keep the newest translation in view. With a LazyColumn the bottom is "last item",
            // and the count change re-runs this once the new row has been measured.
            snapshotFlow { listState.layoutInfo.totalItemsCount }.collectLatest { count ->
                if (count > 0) listState.animateScrollToItem(count - 1)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Transcript",
                style = G1Type.SectionHeader,
                color = G1Colors.TextSecondary,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "$sourceLabel \u2192 $targetLabel",
                style = G1Type.MetricCaption,
                color = G1Colors.TextDim
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(G1Colors.Divider)
        )
        if (phrases.isEmpty() && partialTranscript.isBlank()) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (isListening) {
                    G1MotionView(motion = G1Motion.Listening, modifier = Modifier.size(40.dp))
                    Spacer(Modifier.height(10.dp))
                }
                Text(
                    text = if (isListening) "Listening\u2026" else "No speech yet",
                    style = G1Type.RowValue,
                    color = G1Colors.TextSecondary
                )
            }
        } else {
            // LazyColumn instead of Column + verticalScroll: a long live session used to compose a
            // text row (and its speak button) for every phrase ever spoken, which made later
            // sessions janky and eventually OOM.
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                state = listState
            ) {
                items(
                    items = phrases,
                    key = { phrase -> phrase.id }
                ) { phrase ->
                    PhraseRow(phrase, isSpeaking, onSpeak)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(G1Colors.Divider)
                    )
                }
                if (partialTranscript.isNotBlank()) {
                    item("partial") {
                        Text(
                            text = partialTranscript,
                            style = G1Type.RowValue.copy(fontStyle = FontStyle.Italic),
                            color = G1Colors.TextDim,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhraseRow(
    phrase: TranslatedPhrase,
    isSpeaking: Boolean,
    onSpeak: (TranslatedPhrase) -> Unit
) {
    val translating = phrase.translatedText == "Translating..."
    val showOriginal = phrase.originalText.isNotBlank() &&
        phrase.originalText != phrase.translatedText
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Column(modifier = Modifier.weight(1f)) {
            if (showOriginal) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SpeakerMark(phrase.isSpeakerChange)
                    ConfidenceDot(phrase.confidence)
                    Text(
                        text = phrase.originalText,
                        style = G1Type.RowValue,
                        color = G1Colors.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(5.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!showOriginal) {
                    SpeakerMark(phrase.isSpeakerChange)
                    ConfidenceDot(phrase.confidence)
                }
                if (translating) {
                    G1MotionView(motion = G1Motion.Loading, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Translating\u2026", style = G1Type.RowLabel, color = G1Colors.TextDim)
                } else {
                    Text(
                        text = phrase.translatedText,
                        style = G1Type.RowLabel,
                        color = G1Colors.TextPrimary
                    )
                }
            }
        }
        if (!translating && phrase.translatedText.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .g1Pressable { onSpeak(phrase) },
                contentAlignment = Alignment.Center
            ) {
                G1Icon(
                    name = "icon_play",
                    modifier = Modifier.size(16.dp),
                    tint = if (isSpeaking) G1Colors.Accent else G1Colors.TextSecondary
                )
            }
        }
    }
}

@Composable
private fun SpeakerMark(active: Boolean) {
    if (active) {
        Text(
            text = ">>",
            style = G1Type.MetricCaption,
            color = G1Colors.Accent,
            modifier = Modifier
                .background(G1Colors.SurfaceAlt, RoundedCornerShape(4.dp))
                .padding(horizontal = 5.dp, vertical = 1.dp)
        )
        Spacer(Modifier.width(6.dp))
    }
}

@Composable
private fun ConfidenceDot(confidence: String) {
    val color = when (confidence.lowercase()) {
        "high" -> G1Colors.Success
        "medium" -> G1Colors.Highlight
        "low" -> G1Colors.Alert
        else -> G1Colors.TextDim
    }
    Box(
        modifier = Modifier
            .size(5.dp)
            .background(color, CircleShape)
    )
    Spacer(Modifier.width(6.dp))
}

@Composable
private fun UsageMetric(value: String, caption: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = value, style = G1Type.UsageValue, color = G1Colors.TextPrimary)
        Text(
            text = caption,
            style = G1Type.MetricCaption,
            color = G1Colors.TextSecondary,
            textAlign = TextAlign.Center
        )
    }
}

/** The circular double-arrow from the reference pair card (no glyph for it in the APK's SVG set). */
@Composable
private fun SwapGlyph(tint: androidx.compose.ui.graphics.Color) {
    androidx.compose.foundation.Canvas(modifier = Modifier.size(24.dp)) {
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(
            width = 1.6.dp.toPx(),
            cap = androidx.compose.ui.graphics.StrokeCap.Round
        )
        val r = size.minDimension / 2f - stroke.width
        val c = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
        drawArc(
            color = tint,
            startAngle = 20f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = androidx.compose.ui.geometry.Offset(c.x - r, c.y - r),
            size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
            style = stroke
        )
        drawArc(
            color = tint,
            startAngle = 200f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = androidx.compose.ui.geometry.Offset(c.x - r, c.y - r),
            size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
            style = stroke
        )
        val head = 4.dp.toPx()
        drawLine(tint, androidx.compose.ui.geometry.Offset(c.x + r, c.y - head), androidx.compose.ui.geometry.Offset(c.x + r - head, c.y - head * 0.2f), stroke.width)
        drawLine(tint, androidx.compose.ui.geometry.Offset(c.x - r, c.y + head), androidx.compose.ui.geometry.Offset(c.x - r + head, c.y + head * 0.2f), stroke.width)
    }
}

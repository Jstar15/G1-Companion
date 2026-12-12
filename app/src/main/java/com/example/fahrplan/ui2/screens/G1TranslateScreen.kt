package com.example.fahrplan.ui2.screens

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.unit.dp
import com.example.fahrplan.ui2.components.g1Pressable
import com.example.fahrplan.ui2.components.G1Icon
import com.example.fahrplan.ui2.components.G1Motion
import com.example.fahrplan.ui2.components.G1MotionView
import com.example.fahrplan.ui2.components.G1PrimaryAction
import com.example.fahrplan.ui2.components.G1Scaffold
import com.example.fahrplan.ui2.components.G1Wheel
import com.example.fahrplan.ui2.theme.G1Colors
import com.example.fahrplan.ui2.theme.G1Dimens
import com.example.fahrplan.ui2.theme.G1Theme
import com.example.fahrplan.ui2.theme.G1Type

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
    phrases: List<String>,
    errorMessage: String? = null,
    onOpenLanguagePacks: (() -> Unit)? = null,
    onSelectSource: (String) -> Unit,
    onSelectTarget: (String) -> Unit,
    onSwap: () -> Unit,
    onEngage: () -> Unit,
    onStop: () -> Unit,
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

                if (isListening && phrases.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        phrases.takeLast(6).forEach { line ->
                            Text(text = line, style = G1Type.RowLabel, color = G1Colors.TextPrimary)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                Spacer(Modifier.weight(1f))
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
                    if (isListening) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            G1MotionView(
                                motion = G1Motion.Listening,
                                modifier = Modifier
                                    .size(44.dp)
                                    .padding(bottom = 4.dp)
                            )
                        }
                    }
                    G1PrimaryAction(
                        label = when {
                            isStarting -> "Starting\u2026"
                            isListening -> "Stop"
                            else -> "Engage"
                        },
                        enabled = !isStarting,
                        onClick = { if (isListening) onStop() else onEngage() }
                    )
                }
            }
        }
    }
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

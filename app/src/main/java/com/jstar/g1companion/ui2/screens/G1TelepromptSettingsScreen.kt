package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.data.TelepromptLayout
import com.jstar.g1companion.ui2.data.TelepromptMode
import com.jstar.g1companion.ui2.data.TelepromptSettings
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * Teleprompt settings, rebuilt against the reference sheet (Scrolling Text / Speed / Countdown) and
 * extended with the lens text-size control: fewer characters per line means larger type on the
 * glasses, with a live preview so the choice is obvious before starting.
 */
@Composable
fun G1TelepromptSettingsScreen(
    settings: TelepromptSettings,
    wordCount: Int,
    onChange: (TelepromptSettings) -> Unit,
    onDone: () -> Unit
) {
    val lines = TelepromptLayout.wrapLines(
        "Welcome to G1. Put them on and see what matters.",
        settings.charsPerLine
    )
    val estimated = TelepromptLayout.estimatedSeconds(wordCount, settings.wordsPerMinute)

    G1Theme {
        G1Scaffold(title = "Teleprompt Settings", onBack = onDone) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                G1SectionHeader("Scrolling Text")
                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TelepromptMode.entries.forEach { mode ->
                            val selected = settings.mode == mode
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(56.dp)
                                    .background(
                                        if (selected) G1Colors.SelectedSegment else G1Colors.Surface,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .g1Pressable { onChange(settings.copy(mode = mode)) },
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = mode.label(),
                                    style = G1Type.RowValue,
                                    color = if (selected) G1Colors.TextPrimary else G1Colors.TextSecondary
                                )
                            }
                        }
                    }
                }

                G1SectionHeader("Text Size")
                G1Group {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(text = "Aa", style = G1Type.Helper, color = G1Colors.TextDim)
                            // The slider position is inverted: dragging RIGHT must make the type
                            // LARGER, which means FEWER characters per line. Binding the position
                            // straight to charsPerLine made "right" produce smaller text, the
                            // opposite of the big "Aa" hint on that side.
                            Slider(
                                value = (CHARS_MAX + CHARS_MIN - settings.charsPerLine).toFloat(),
                                onValueChange = { position ->
                                    val chars = (CHARS_MAX + CHARS_MIN - position.toInt())
                                        .coerceIn(CHARS_MIN, CHARS_MAX)
                                    onChange(settings.copy(charsPerLine = chars))
                                },
                                valueRange = CHARS_MIN.toFloat()..CHARS_MAX.toFloat(),
                                colors = SliderDefaults.colors(
                                    thumbColor = G1Colors.TextBright,
                                    activeTrackColor = G1Colors.TextPrimary,
                                    inactiveTrackColor = G1Colors.Divider
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp)
                            )
                            Text(text = "Aa", style = G1Type.RowLabel, color = G1Colors.TextPrimary)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${settings.charsPerLine} chars/line",
                                style = G1Type.Helper,
                                color = G1Colors.TextSecondary
                            )
                            Text(
                                text = "Larger type",
                                style = G1Type.Helper,
                                color = G1Colors.TextDim
                            )
                        }
                    }
                    G1GroupDivider()
                    Column(modifier = Modifier.padding(16.dp)) {
                        lines.forEach { line ->
                            Text(
                                text = line,
                                style = if (settings.charsPerLine <= 28) {
                                    G1Type.RowLabel
                                } else {
                                    G1Type.RowValue
                                },
                                color = G1Colors.TextSecondary,
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                G1SectionHeader("Speed")
                G1Group {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Slider(
                            value = settings.wordsPerMinute.toFloat(),
                            onValueChange = {
                                onChange(settings.copy(wordsPerMinute = it.toInt()))
                            },
                            valueRange = 90f..240f,
                            colors = SliderDefaults.colors(
                                thumbColor = G1Colors.TextBright,
                                activeTrackColor = G1Colors.TextPrimary,
                                inactiveTrackColor = G1Colors.Divider
                            )
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Reading Speed: ${settings.wordsPerMinute} wpm",
                                style = G1Type.RowValue,
                                color = G1Colors.TextSecondary
                            )
                            Text(
                                text = "Estimated Time: ${TelepromptLayout.estimateClock(estimated)}",
                                style = G1Type.RowValue,
                                color = G1Colors.TextSecondary
                            )
                        }
                    }
                }

                G1SectionHeader("Countdown")
                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(0, 5, 10).forEach { seconds ->
                            val selected = settings.countdownSeconds == seconds
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(56.dp)
                                    .background(
                                        if (selected) G1Colors.SelectedSegment else G1Colors.Surface,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .g1Pressable {
                                        onChange(settings.copy(countdownSeconds = seconds))
                                    },
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "${seconds}s",
                                    style = G1Type.RowValue,
                                    color = if (selected) G1Colors.TextPrimary else G1Colors.TextSecondary
                                )
                            }
                        }
                    }
                }

                G1SectionHeader("Loop")
                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(false to "Off", true to "On").forEach { (value, label) ->
                            val selected = settings.loop == value
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(56.dp)
                                    .background(
                                        if (selected) G1Colors.SelectedSegment else G1Colors.Surface,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .g1Pressable { onChange(settings.copy(loop = value)) },
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = label,
                                    style = G1Type.RowValue,
                                    color = if (selected) G1Colors.TextPrimary else G1Colors.TextSecondary
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(G1Dimens.SectionGap))
                G1PrimaryAction(label = "Confirm", onClick = onDone)
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

private fun TelepromptMode.label(): String = when (this) {
    TelepromptMode.AI -> "AI"
    TelepromptMode.Manual -> "Manual"
    TelepromptMode.Auto -> "Auto"
}

/** Text-size slider bounds; a smaller characters-per-line value renders larger type. */
private const val CHARS_MIN = 20
private const val CHARS_MAX = 60

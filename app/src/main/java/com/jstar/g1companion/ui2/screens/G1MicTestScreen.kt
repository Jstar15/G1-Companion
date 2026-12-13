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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * Mic test in the G1 theme: live input level plus detected sound classes while a short test runs.
 * Test audio is discarded, so nothing is added to Quick Note.
 */
@Composable
fun G1MicTestScreen(
    sourceLabel: String,
    isRecording: Boolean,
    amplitude: Float,
    detectedEvents: List<Pair<String, Float>>,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onBack: () -> Unit
) {
    G1Theme {
        G1Scaffold(title = "Mic Test", onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(Modifier.height(G1Dimens.GroupGap))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        .padding(horizontal = 20.dp, vertical = 18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "Input", style = G1Type.RowLabel, color = G1Colors.TextPrimary)
                        Text(
                            text = sourceLabel,
                            style = G1Type.RowValue,
                            color = G1Colors.TextSecondary
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { amplitude.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp),
                        color = when {
                            amplitude > 0.75f -> G1Colors.Alert
                            amplitude > 0.15f -> G1Colors.Success
                            else -> G1Colors.TextSecondary
                        },
                        trackColor = G1Colors.Divider
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (isRecording) {
                            "Level ${(amplitude.coerceIn(0f, 1f) * 100).toInt()}%"
                        } else {
                            "Idle - start a test to watch the level"
                        },
                        style = G1Type.RowValue,
                        color = G1Colors.TextSecondary
                    )
                }

                G1SectionHeader("Detected sounds")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (detectedEvents.isEmpty()) {
                        Text(
                            text = if (isRecording) "Listening\u2026" else "No detections yet.",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextSecondary
                        )
                    } else {
                        detectedEvents.take(6).forEach { (label, score) ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = label,
                                    style = G1Type.RowValue,
                                    color = G1Colors.TextPrimary
                                )
                                Text(
                                    text = "${(score * 100).toInt()}%",
                                    style = G1Type.RowValue,
                                    color = G1Colors.TextSecondary
                                )
                            }
                        }
                    }
                }

                G1HelperText(
                    "Test audio is discarded, so nothing is added to Quick Note. Use it to check the mic " +
                        "or compare sources."
                )

                Spacer(Modifier.height(16.dp))
                G1PrimaryAction(
                    label = if (isRecording) "Stop test" else "Start test",
                    onClick = { if (isRecording) onStop() else onStart() }
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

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
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type
import kotlin.math.roundToInt

/** Ranges the firmware accepts for the HUD position (0x3B) and focal depth (0x26). */
const val G1DisplayHeightMax = 8
const val G1DisplayDepthMax = 9

/** `Height 4 / Depth 5` summary used by the display page and its tests. */
fun displaySummary(height: Int, depth: Int): String =
    "Height ${height.coerceIn(0, G1DisplayHeightMax)} / Depth ${depth.coerceIn(1, G1DisplayDepthMax)}"

/**
 * Display position and focal depth, the same 0x3B/0x26 settings the classic screen exposes: two live
 * sliders, a temporary preview on the glasses, and a save that persists.
 */
@Composable
fun G1DisplaySettingsScreen(
    height: Int,
    depth: Int,
    isConnected: Boolean,
    isLoading: Boolean,
    statusMessage: String?,
    onSetHeight: (Int) -> Unit,
    onSetDepth: (Int) -> Unit,
    onPreview: () -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit
) {
    G1Theme {
        G1Scaffold(title = "Display", onBack = onBack) { modifier ->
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
                        Text(
                            text = "Position",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary
                        )
                        Text(
                            text = if (isConnected) displaySummary(height, depth) else "\u2014",
                            style = G1Type.RowValue,
                            color = G1Colors.TextSecondary
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Height",
                        style = G1Type.RowValue,
                        color = G1Colors.TextSecondary
                    )
                    Slider(
                        value = height.toFloat(),
                        onValueChange = { onSetHeight(it.roundToInt()) },
                        valueRange = 0f..G1DisplayHeightMax.toFloat(),
                        steps = G1DisplayHeightMax - 1,
                        enabled = isConnected,
                        colors = sliderColors()
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Focal depth",
                        style = G1Type.RowValue,
                        color = G1Colors.TextSecondary
                    )
                    Slider(
                        value = depth.toFloat(),
                        onValueChange = { onSetDepth(it.roundToInt()) },
                        valueRange = 1f..G1DisplayDepthMax.toFloat(),
                        steps = G1DisplayDepthMax - 2,
                        enabled = isConnected,
                        colors = sliderColors()
                    )
                }

                G1SectionHeader("Apply")
                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .g1Pressable(enabled = isConnected && !isLoading, onClick = onPreview)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Preview on glasses",
                            style = G1Type.RowLabel,
                            color = if (isConnected) G1Colors.TextPrimary else G1Colors.TextDim
                        )
                        Text(
                            text = if (isLoading) "Working" else "Preview",
                            style = G1Type.RowValue,
                            color = G1Colors.Accent
                        )
                    }
                }

                if (!statusMessage.isNullOrBlank()) {
                    G1HelperText(statusMessage)
                } else {
                    G1HelperText(
                        "Raise the height if the HUD sits too low; increase depth to push it further away."
                    )
                }

                Spacer(Modifier.height(16.dp))
                G1PrimaryAction(
                    label = if (isConnected) "Save to glasses" else "Connect the glasses to save",
                    enabled = isConnected && !isLoading,
                    onClick = onSave
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun sliderColors() = SliderDefaults.colors(
    thumbColor = G1Colors.TextBright,
    activeTrackColor = G1Colors.TextSecondary,
    inactiveTrackColor = G1Colors.Divider
)

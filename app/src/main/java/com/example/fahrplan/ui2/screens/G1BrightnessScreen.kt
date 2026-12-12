package com.example.fahrplan.ui2.screens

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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.fahrplan.ui2.components.G1Group
import com.example.fahrplan.ui2.components.G1GroupDivider
import com.example.fahrplan.ui2.components.G1HelperText
import com.example.fahrplan.ui2.components.G1Scaffold
import com.example.fahrplan.ui2.components.G1SectionHeader
import com.example.fahrplan.ui2.theme.G1Colors
import com.example.fahrplan.ui2.theme.G1Dimens
import com.example.fahrplan.ui2.theme.G1Theme
import com.example.fahrplan.ui2.theme.G1Type
import kotlin.math.roundToInt

/** Brightness range reported by the glasses (`0..42`). */
const val G1BrightnessMax = 42

/** Percentage shown in the UI for a raw brightness level. */
fun brightnessPercent(level: Int): Int =
    ((level.coerceIn(0, G1BrightnessMax).toFloat() / G1BrightnessMax) * 100f).roundToInt()

/**
 * Brightness control, in the reference's card/slider idiom: live level, a slider that writes back to
 * the glasses, and an auto-brightness switch. All three are the real `0x04` display calls.
 */
@Composable
fun G1BrightnessScreen(
    level: Int,
    isAuto: Boolean,
    isConnected: Boolean,
    onSetLevel: (Int) -> Unit,
    onSetAuto: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    G1Theme {
        G1Scaffold(title = "Brightness", onBack = onBack) { modifier ->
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
                            text = "Display brightness",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary
                        )
                        Text(
                            text = if (isConnected) "${brightnessPercent(level)}%" else "\u2014",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextSecondary
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Slider(
                        value = level.toFloat(),
                        onValueChange = { onSetLevel(it.roundToInt()) },
                        valueRange = 0f..G1BrightnessMax.toFloat(),
                        enabled = isConnected,
                        colors = SliderDefaults.colors(
                            thumbColor = G1Colors.TextBright,
                            activeTrackColor = G1Colors.TextSecondary,
                            inactiveTrackColor = G1Colors.Divider
                        )
                    )
                }

                G1SectionHeader("Display")
                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Auto Brightness",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = isAuto,
                            onCheckedChange = onSetAuto,
                            enabled = isConnected,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = G1Colors.TextBright,
                                checkedTrackColor = G1Colors.Accent,
                                uncheckedThumbColor = G1Colors.TextSecondary,
                                uncheckedTrackColor = G1Colors.Divider
                            )
                        )
                    }
                    G1GroupDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Range",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary
                        )
                        Text(
                            text = "0 \u2013 $G1BrightnessMax",
                            style = G1Type.RowValue,
                            color = G1Colors.TextSecondary
                        )
                    }
                }
                G1HelperText("Sliding writes straight to the glasses; auto brightness follows the light sensor.")
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1Switch
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type
import kotlin.math.roundToInt

/** Brightness range reported by the glasses (`0..42`). */
const val G1BrightnessMax = 42

/** Percentage shown in the UI for a raw brightness level. */
fun brightnessPercent(level: Int): Int =
    ((level.coerceIn(0, G1BrightnessMax).toFloat() / G1BrightnessMax) * 100f).roundToInt()

/**
 * Subtitle of the Home brightness tile.
 *
 * The tile used the auto-brightness glyph in both modes, so there was no way to tell whether the
 * glasses were following their light sensor. The suffix (and the glyph, in `G1HomeScreen`) now make
 * the mode explicit; `null` level means "not connected / unknown".
 */
fun brightnessTileSubtitle(level: Int?, isAuto: Boolean): String {
    if (level == null) return "\u2014"
    val percent = "${brightnessPercent(level)}%"
    return if (isAuto) "$percent \u00b7 Auto" else percent
}

/** Icon name the Home brightness tile shows for the current mode. */
fun brightnessTileIcon(isAuto: Boolean): String =
    if (isAuto) "icon_auto_brightness" else "icon_brightness"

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
                        G1Switch(
                            checked = isAuto,
                            onCheckedChange = onSetAuto,
                            enabled = isConnected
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

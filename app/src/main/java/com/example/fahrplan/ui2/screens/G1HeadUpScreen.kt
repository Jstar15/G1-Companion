package com.example.fahrplan.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import com.example.fahrplan.ui2.components.g1Pressable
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

/**
 * HeadUp Settings, rebuilt against `docs/ui-reference/probe/headup_settings.png`.
 *
 * Current angle is live from the glasses, the slider writes it back, and recalibration sends the
 * posture-calibration request. The reference's "HeadUp Display" master toggle has no counterpart in
 * our protocol, so the page shows the live angle instead of faking a switch.
 */
@Composable
fun G1HeadUpScreen(
    angle: Int,
    isConnected: Boolean,
    onSetAngle: (Int) -> Unit,
    onRecalibrate: () -> Unit,
    onBack: () -> Unit
) {
    G1Theme {
        G1Scaffold(title = "HeadUp Settings", onBack = onBack) { modifier ->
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
                            text = "Current Angle",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary
                        )
                        Text(
                            text = if (isConnected) "$angle\u00B0" else "\u2014",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextSecondary
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Slider(
                        value = angle.toFloat(),
                        onValueChange = { onSetAngle(it.roundToInt()) },
                        valueRange = 0f..45f,
                        enabled = isConnected,
                        colors = SliderDefaults.colors(
                            thumbColor = G1Colors.TextBright,
                            activeTrackColor = G1Colors.TextSecondary,
                            inactiveTrackColor = G1Colors.Divider
                        )
                    )
                }

                G1SectionHeader("Calibration")
                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .g1Pressable(enabled = isConnected, onClick = onRecalibrate)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Recalibrate 0\u00B0 Position",
                            style = G1Type.RowLabel,
                            color = if (isConnected) G1Colors.TextPrimary else G1Colors.TextDim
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
                            text = "Default HeadUp Angle",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary
                        )
                        Text(
                            text = "0\u00B0",
                            style = G1Type.RowValue,
                            color = G1Colors.TextSecondary
                        )
                    }
                }
                G1HelperText("Sit or stand in your natural forward-looking posture before recalibrating.")
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

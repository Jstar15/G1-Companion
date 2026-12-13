package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.G1HeadUpDial
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * HeadUp Settings, rebuilt against `docs/ui-reference/10-headup-settings.png`.
 *
 * The angle is set directly on the reference's own dial artwork: drag anywhere on the arc and the
 * handle plus the degree readout follow the printed 0-60 degree ticks. Recalibrate and the default
 * reset sit below, exactly like the original.
 */
@Composable
fun G1HeadUpScreen(
    angle: Int,
    isConnected: Boolean,
    onSetAngle: (Int) -> Unit,
    onSetDefault: () -> Unit,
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
                        .padding(horizontal = 16.dp, vertical = 18.dp)
                ) {
                    Text(
                        text = if (isConnected) {
                            "Drag the slider to adjust your HeadUp angle."
                        } else {
                            "Connect the glasses to adjust your HeadUp angle."
                        },
                        style = G1Type.RowValue,
                        color = G1Colors.TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    G1HeadUpDial(
                        angle = angle,
                        enabled = isConnected,
                        onAngleChange = onSetAngle,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Note: 0\u00B0 Position (Horizontal position) is the position when you " +
                            "look ahead naturally.",
                        style = G1Type.RowValue,
                        color = G1Colors.TextDim,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                    )
                }

                Spacer(Modifier.height(16.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        .g1Pressable(enabled = isConnected, onClick = onRecalibrate)
                        .padding(vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Recalibrate 0\u00B0 Position",
                        style = G1Type.RowLabel,
                        color = if (isConnected) G1Colors.TextPrimary else G1Colors.TextDim
                    )
                }

                Spacer(Modifier.height(12.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        .g1Pressable(enabled = isConnected, onClick = onSetDefault)
                        .padding(vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Default HeadUp Angle",
                        style = G1Type.RowLabel,
                        color = if (isConnected) G1Colors.TextPrimary else G1Colors.TextDim
                    )
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

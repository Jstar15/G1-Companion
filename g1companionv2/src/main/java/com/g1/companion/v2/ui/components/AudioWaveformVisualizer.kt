package com.g1.companion.v2.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.g1.companion.v2.ui.theme.CyanAccent
import com.g1.companion.v2.ui.theme.EmeraldGreen
import kotlin.math.abs
import kotlin.math.sin

/**
 * Classic centered audio waveform visualizer mirroring the original app's visual style.
 * Uses a centered bell-curve height distribution and continuous sine phase animation.
 */
@Composable
fun AudioWaveformVisualizer(
    amplitude: Float,
    isListening: Boolean,
    modifier: Modifier = Modifier,
    barCount: Int = 17
) {
    val animatedAmplitude by animateFloatAsState(
        targetValue = if (isListening) amplitude.coerceIn(0.05f, 1f) else 0.05f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessHigh
        ),
        label = "waveformAmplitude"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "waveformPhase")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phaseAnimation"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val centerIndex = barCount / 2
        repeat(barCount) { index ->
            val distance = abs(index - centerIndex)
            val heightFactor = (1.0f - (distance * 0.08f)).coerceAtLeast(0.25f)
            val waveJitter = if (isListening) (sin(phase + index * 0.5f) * 0.06f) else 0f
            val barHeight = ((animatedAmplitude + waveJitter) * 120 * heightFactor).coerceIn(6f, 120f).dp

            Box(
                modifier = Modifier
                    .padding(horizontal = 2.dp)
                    .width(4.dp)
                    .height(barHeight)
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                CyanAccent,
                                EmeraldGreen
                            )
                        )
                    )
            )
        }
    }
}

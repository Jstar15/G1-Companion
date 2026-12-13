package com.jstar.g1companion.ui2.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/**
 * Press feedback that matches the reference app: no ripple, no highlight overlay — just a short dim
 * while the finger is down. Use this instead of [Modifier.clickable] on every surface that exists in
 * the original UI (rows, cards, glyph buttons).
 */
@Composable
fun Modifier.g1Pressable(
    enabled: Boolean = true,
    pressedAlpha: Float = 0.62f,
    onClick: () -> Unit
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val alpha by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedAlpha else 1f,
        label = "g1PressAlpha"
    )
    return this
        .graphicsLayer { this.alpha = alpha }
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onClick = onClick
        )
}

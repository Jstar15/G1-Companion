package com.jstar.g1companion.ui2.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

/**
 * Applies the selected palette (reference dark theme, or the light Bright Mode) and maps it onto
 * Material's scheme so stock components inherit our colours.
 *
 * `G1Colors` values are snapshot-backed, so flipping [G1Appearance.mode] recolours every screen.
 */
@Composable
fun G1Theme(
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (G1Appearance.mode) {
        "light" -> false
        "dark" -> true
        else -> systemDark
    }
    if (dark) G1Colors.applyDark() else G1Colors.applyLight()

    val scheme = if (dark) {
        darkColorScheme(
            primary = G1Colors.TextPrimary,
            onPrimary = G1Colors.Surface,
            secondary = G1Colors.TextSecondary,
            onSecondary = G1Colors.Surface,
            background = G1Colors.Background,
            onBackground = G1Colors.TextPrimary,
            surface = G1Colors.Surface,
            onSurface = G1Colors.TextPrimary,
            surfaceVariant = G1Colors.SurfaceAlt,
            onSurfaceVariant = G1Colors.TextSecondary,
            outline = G1Colors.Divider,
            error = G1Colors.Alert,
            onError = G1Colors.TextBright,
            scrim = G1Colors.Scrim
        )
    } else {
        lightColorScheme(
            primary = G1Colors.TextPrimary,
            onPrimary = G1Colors.Surface,
            secondary = G1Colors.TextSecondary,
            onSecondary = G1Colors.Surface,
            background = G1Colors.Background,
            onBackground = G1Colors.TextPrimary,
            surface = G1Colors.Surface,
            onSurface = G1Colors.TextPrimary,
            surfaceVariant = G1Colors.SurfaceAlt,
            onSurfaceVariant = G1Colors.TextSecondary,
            outline = G1Colors.Divider,
            error = G1Colors.Alert,
            onError = G1Colors.TextBright,
            scrim = G1Colors.Scrim
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

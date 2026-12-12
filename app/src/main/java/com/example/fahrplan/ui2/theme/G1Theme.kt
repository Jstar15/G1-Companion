package com.example.fahrplan.ui2.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

/**
 * Dark-first theme matching the shipped Even G1 app.
 *
 * The app is dark-only in the clone; Material's scheme is mapped onto our tokens so any stock
 * component that still slips through (text fields, ripples) inherits the right colours instead of
 * the old blue Material palette.
 */
@Composable
fun G1Theme(
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val scheme = darkColorScheme(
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
    MaterialTheme(colorScheme = scheme, content = content)
}

package com.jstar.g1companion.ui2.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** Palette holder used by [G1Colors] to swap themes at runtime. */
private data class Palette(
    val background: Color,
    val surface: Color,
    val selectedSegment: Color,
    val surfaceAlt: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textDim: Color,
    val textBright: Color,
    val accent: Color,
    val alert: Color,
    val highlight: Color,
    val success: Color,
    val divider: Color,
    val scrim: Color
)

/** Sampled from the shipped app (docs/ui-reference). */
private val DarkPalette = Palette(
    background = Color(0xFF2A2A2A),
    surface = Color(0xFF232323),
    selectedSegment = Color(0xFF343434),
    surfaceAlt = Color(0xFF252525),
    textPrimary = Color(0xFFD3D3D3),
    textSecondary = Color(0xFF919191),
    textDim = Color(0xFF656565),
    textBright = Color(0xFFEEEEEE),
    accent = Color(0xFF5C8EDC),
    alert = Color(0xFFFF453A),
    highlight = Color(0xFFFEF991),
    success = Color(0xFF5FC95A),
    divider = Color(0x12FFFFFF),
    scrim = Color(0xCC000000)
)

/** Bright Mode: the same structure with inverted elevation and accessible contrast. */
private val LightPalette = Palette(
    background = Color(0xFFF2F2F0),
    surface = Color(0xFFFFFFFF),
    selectedSegment = Color(0xFFE4E4E1),
    surfaceAlt = Color(0xFFFAFAF8),
    textPrimary = Color(0xFF1C1C1C),
    textSecondary = Color(0xFF6B6B6B),
    textDim = Color(0xFF9C9C9C),
    textBright = Color(0xFF000000),
    accent = Color(0xFF2F6BD8),
    alert = Color(0xFFD43B32),
    highlight = Color(0xFFE7E39A),
    success = Color(0xFF2E7D46),
    divider = Color(0x14000000),
    scrim = Color(0x99000000)
)

/**
 * Tokens sampled pixel-for-pixel from the shipped Even G1 app, plus the Bright Mode palette.
 *
 * The values are snapshot-backed, so switching Automatic / Bright / Dark recolours every screen
 * that reads them.
 */
object G1Colors {
    var Background by mutableStateOf(DarkPalette.background); private set
    var Surface by mutableStateOf(DarkPalette.surface); private set
    var SelectedSegment by mutableStateOf(DarkPalette.selectedSegment); private set
    var SurfaceAlt by mutableStateOf(DarkPalette.surfaceAlt); private set
    var TextPrimary by mutableStateOf(DarkPalette.textPrimary); private set
    var TextSecondary by mutableStateOf(DarkPalette.textSecondary); private set
    var TextDim by mutableStateOf(DarkPalette.textDim); private set
    var TextBright by mutableStateOf(DarkPalette.textBright); private set
    var Accent by mutableStateOf(DarkPalette.accent); private set
    var Alert by mutableStateOf(DarkPalette.alert); private set
    var Highlight by mutableStateOf(DarkPalette.highlight); private set
    var Success by mutableStateOf(DarkPalette.success); private set
    var Divider by mutableStateOf(DarkPalette.divider); private set
    var Scrim by mutableStateOf(DarkPalette.scrim); private set

    /**
     * Which palette is currently applied, or null before the first application.
     *
     * [applyDark]/[applyLight] use it to skip redundant writes: `G1Theme` is called by 36 screens, so
     * every navigation used to rewrite all 14 colour snapshots (during composition, from two screens
     * at once during a transition).
     */
    private var appliedDark: Boolean? = null

    fun applyDark() {
        if (appliedDark == true) return
        appliedDark = true
        apply(DarkPalette)
    }

    fun applyLight() {
        if (appliedDark == false) return
        appliedDark = false
        apply(LightPalette)
    }

    private fun apply(p: Palette) {
        Background = p.background
        Surface = p.surface
        SelectedSegment = p.selectedSegment
        SurfaceAlt = p.surfaceAlt
        TextPrimary = p.textPrimary
        TextSecondary = p.textSecondary
        TextDim = p.textDim
        TextBright = p.textBright
        Accent = p.accent
        Alert = p.alert
        Highlight = p.highlight
        Success = p.success
        Divider = p.divider
        Scrim = p.scrim
    }
}

/**
 * Which theme the app should paint, driven by the stored preference. `system` follows the phone.
 */
object G1Appearance {
    var mode by mutableStateOf("system")

    /**
     * True when the light palette is in use.
     *
     * `mode` alone is not enough: it defaults to `"system"`, so a `mode == "light"` check is false on
     * a light phone. This resolves `"system"` the same way [G1Theme] does.
     */
    @androidx.compose.runtime.Composable
    fun isLight(): Boolean = when (mode) {
        "light" -> true
        "dark" -> false
        else -> !androidx.compose.foundation.isSystemInDarkTheme()
    }
}

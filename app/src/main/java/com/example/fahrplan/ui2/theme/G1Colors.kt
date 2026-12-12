package com.example.fahrplan.ui2.theme

import androidx.compose.ui.graphics.Color

/**
 * Tokens sampled pixel-for-pixel from the shipped Even G1 app (see docs/ui-reference/).
 *
 * Note the inverted elevation: the page background is *lighter* than the cards.
 * Sampling method: palette histogram + margin-vs-card probes on 1080x2400 captures.
 */
object G1Colors {
    /** Page background (margins, gaps between cards). */
    val Background = Color(0xFF2A2A2A)

    /** Card / group surface \u2014 darker than the page. */
    val Surface = Color(0xFF232323)

    /** Slightly lifted surface used by the HUD preview card. */
    /** Selected pill in segmented controls, one step above the card surface. */
    val SelectedSegment = Color(0xFF343434)

    val SurfaceAlt = Color(0xFF252525)

    /** Primary copy. */
    val TextPrimary = Color(0xFFD3D3D3)

    /** Section headers, trailing values, secondary copy. */
    val TextSecondary = Color(0xFF919191)

    /** Disabled / tertiary glyphs. */
    val TextDim = Color(0xFF656565)

    /** Full-brightness copy (headline numbers, selected wheel row). */
    val TextBright = Color(0xFFEEEEEE)

    /** Map dot / active state. */
    val Accent = Color(0xFF5C8EDC)

    /** Destructive + notification badge. */
    val Alert = Color(0xFFFF453A)

    /** Highlight accent seen in HUD/dashboard assets. */
    val Highlight = Color(0xFFFEF991)

    /** Battery / success indicator. */
    val Success = Color(0xFF5FC95A)

    /** Hairline inside a group (white at 7 %). */
    val Divider = Color(0x12FFFFFF)

    /** Scrim behind sheets. */
    val Scrim = Color(0xCC000000)
}

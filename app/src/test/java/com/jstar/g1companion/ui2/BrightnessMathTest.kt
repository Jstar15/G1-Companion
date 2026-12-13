package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.screens.G1BrightnessMax
import com.jstar.g1companion.ui2.screens.brightnessPercent
import com.jstar.g1companion.ui2.screens.brightnessTileIcon
import com.jstar.g1companion.ui2.screens.brightnessTileSubtitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Brightness percentage mapping shown on the Brightness page and the Home tile. */
class BrightnessMathTest {

    @Test
    fun `maps raw levels to percentages`() {
        assertEquals(0, brightnessPercent(0))
        assertEquals(50, brightnessPercent(21))
        assertEquals(100, brightnessPercent(G1BrightnessMax))
    }

    @Test
    fun `clamps out-of-range levels`() {
        assertEquals(0, brightnessPercent(-5))
        assertEquals(100, brightnessPercent(999))
    }

    // Home tile: auto and manual must be visually distinguishable (icon + subtitle).

    @Test
    fun `auto mode appends the suffix and uses the auto glyph`() {
        assertEquals("76% \u00b7 Auto", brightnessTileSubtitle(level = 32, isAuto = true))
        assertEquals("icon_auto_brightness", brightnessTileIcon(isAuto = true))
    }

    @Test
    fun `manual mode shows only the percentage and the plain glyph`() {
        assertEquals("76%", brightnessTileSubtitle(level = 32, isAuto = false))
        assertEquals("icon_brightness", brightnessTileIcon(isAuto = false))
    }

    @Test
    fun `auto and manual subtitles never collide`() {
        for (level in listOf(0, 21, G1BrightnessMax)) {
            val auto = brightnessTileSubtitle(level, isAuto = true)
            val manual = brightnessTileSubtitle(level, isAuto = false)
            assertNotEquals("level $level renders identically in both modes", manual, auto)
            assertEquals(manual, auto.substringBefore(" \u00b7"))
        }
    }

    @Test
    fun `the two modes never share a glyph`() {
        assertNotEquals(brightnessTileIcon(isAuto = false), brightnessTileIcon(isAuto = true))
    }

    @Test
    fun `an unknown level renders a dash in both modes`() {
        assertEquals("\u2014", brightnessTileSubtitle(level = null, isAuto = true))
        assertEquals("\u2014", brightnessTileSubtitle(level = null, isAuto = false))
    }
}

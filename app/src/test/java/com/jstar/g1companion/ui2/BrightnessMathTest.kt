package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.screens.G1BrightnessMax
import com.jstar.g1companion.ui2.screens.brightnessPercent
import org.junit.Assert.assertEquals
import org.junit.Test

/** Brightness percentage mapping shown on the Brightness page. */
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
}

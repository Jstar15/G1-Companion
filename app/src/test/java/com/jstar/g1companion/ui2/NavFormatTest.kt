package com.jstar.g1companion.ui2

import com.jstar.g1companion.core.G1DistanceUnit
import com.jstar.g1companion.ui2.screens.G1NavFormat
import org.junit.Assert.assertEquals
import org.junit.Test

/** Formatting rules for the Navigate page. */
class NavFormatTest {

    @Test
    fun `distances render with the right unit`() {
        assertEquals("350 m", G1NavFormat.distance(350, G1DistanceUnit.METERS))
        assertEquals("900 ft", G1NavFormat.distance(900, G1DistanceUnit.FEET))
    }

    @Test
    fun `kilometres and miles are shown in whole units, not divided by ten`() {
        // The parser already converts a fractional km into metres, so a value here is a whole
        // kilometre. It used to be divided by 10 and rendered one tenth of its real size.
        assertEquals("2 km", G1NavFormat.distance(2, G1DistanceUnit.KILOMETERS))
        assertEquals("12 km", G1NavFormat.distance(12, G1DistanceUnit.KILOMETERS))
        assertEquals("1 mi", G1NavFormat.distance(1, G1DistanceUnit.MILES))
        assertEquals("12 mi", G1NavFormat.distance(12, G1DistanceUnit.MILES))
    }

    @Test
    fun `cue meta joins eta and remaining without duplicating separators`() {
        assertEquals("14:32 - 1.2 km", G1NavFormat.cueMeta("14:32", "1.2 km"))
        assertEquals("14:32", G1NavFormat.cueMeta("14:32", ""))
        assertEquals("", G1NavFormat.cueMeta("", ""))
    }

    @Test
    fun `zoom label reflects the mode and heading`() {
        assertEquals("Drive - 137", G1NavFormat.zoomLabel(true, 137.4f))
        assertEquals("Walk - 0", G1NavFormat.zoomLabel(false, 0f))
    }
}

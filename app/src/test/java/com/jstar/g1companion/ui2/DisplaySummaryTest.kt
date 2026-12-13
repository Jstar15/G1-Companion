package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.screens.G1DisplayDepthMax
import com.jstar.g1companion.ui2.screens.G1DisplayHeightMax
import com.jstar.g1companion.ui2.screens.displaySummary
import org.junit.Assert.assertEquals
import org.junit.Test

/** Position/depth summary shown on the Display page. */
class DisplaySummaryTest {

    @Test
    fun `summary reports both values`() {
        assertEquals("Height 4 / Depth 5", displaySummary(4, 5))
    }

    @Test
    fun `summary clamps values into the firmware ranges`() {
        assertEquals(
            "Height $G1DisplayHeightMax / Depth 1",
            displaySummary(99, -4)
        )
        assertEquals("Height 0 / Depth $G1DisplayDepthMax", displaySummary(-1, 42))
    }
}

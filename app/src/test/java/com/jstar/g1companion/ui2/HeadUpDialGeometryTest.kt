package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.components.HeadUpDialGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dial geometry shared by the HeadUp illustration and the drag handler. */
class HeadUpDialGeometryTest {

    private val width = 1083f
    private val height = 1008f

    @Test
    fun `angles are clamped to the dial range`() {
        assertEquals(0, HeadUpDialGeometry.clamp(-20))
        assertEquals(60, HeadUpDialGeometry.clamp(140))
        assertEquals(30, HeadUpDialGeometry.clamp(30))
    }

    @Test
    fun `zero degrees sits on the horizontal baseline to the right of the eye`() {
        val (x, y) = HeadUpDialGeometry.pointFor(0, width, height)
        val centerY = HeadUpDialGeometry.CENTER_Y * height
        assertEquals(centerY, y, 0.5f)
        assertTrue(x > HeadUpDialGeometry.CENTER_X * width)
    }

    @Test
    fun `sixty degrees sits above and left of the zero point`() {
        val (x0, y0) = HeadUpDialGeometry.pointFor(0, width, height)
        val (x60, y60) = HeadUpDialGeometry.pointFor(60, width, height)
        assertTrue(x60 < x0)
        assertTrue(y60 < y0)
    }

    @Test
    fun `dragging back onto the arc returns the same angle`() {
        for (angle in listOf(0, 10, 25, 45, 60)) {
            val (x, y) = HeadUpDialGeometry.pointFor(angle, width, height)
            assertEquals(angle, HeadUpDialGeometry.angleFor(x, y, width, height))
        }
    }

    @Test
    fun `drags outside the arc are clamped`() {
        assertEquals(0, HeadUpDialGeometry.angleFor(width, height * 0.95f, width, height))
        assertEquals(60, HeadUpDialGeometry.angleFor(0f, 0f, width, height))
    }
}

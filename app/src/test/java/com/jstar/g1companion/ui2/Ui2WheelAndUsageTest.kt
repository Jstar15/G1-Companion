package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.components.WheelMath
import com.jstar.g1companion.ui2.data.UsageMath
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure maths behind the language wheel and the local usage counters.
 * These are the parts of the new screens that can regress silently, so they are pinned here.
 */
class Ui2WheelAndUsageTest {

    @Test
    fun `wheel centre index rounds to the nearest row`() {
        // 34 dp row at 2.75 density = 94 px
        assertEquals(3, WheelMath.centeredIndex(3, 0, 94))
        assertEquals(3, WheelMath.centeredIndex(3, 40, 94))
        assertEquals(4, WheelMath.centeredIndex(3, 60, 94))
        assertEquals(5, WheelMath.centeredIndex(4, 94, 94))
    }

    @Test
    fun `wheel centre index tolerates a zero row height`() {
        assertEquals(7, WheelMath.centeredIndex(7, 30, 0))
    }

    @Test
    fun `wheel rows dim with distance from the centre`() {
        assertEquals(1f, WheelMath.alphaForDistance(0))
        assertEquals(0.55f, WheelMath.alphaForDistance(1))
        assertEquals(0.55f, WheelMath.alphaForDistance(-1))
        assertEquals(0.28f, WheelMath.alphaForDistance(2))
        assertEquals(0.08f, WheelMath.alphaForDistance(9))
    }

    @Test
    fun `usage accumulates inside the same month`() {
        val (month, _) = UsageMath.accumulate("2026-12", 120L, "2026-12", 30L)
        assertEquals(150L, month)
    }

    @Test
    fun `usage rolls over when the month changes`() {
        val (month, _) = UsageMath.accumulate("2026-11", 600L, "2026-12", 60L)
        assertEquals(60L, month)
    }

    @Test
    fun `usage ignores non positive deltas`() {
        val (month, _) = UsageMath.accumulate("2026-12", 120L, "2026-12", 0L)
        assertEquals(120L, month)
    }

    @Test
    fun `usage never subtracts a negative delta`() {
        val (month, total) = UsageMath.accumulate("2026-12", 120L, "2026-12", -30L)
        assertEquals(120L, month)
        assertEquals(0L, total)
    }

    @Test
    fun `usage cannot go negative from a corrupt stored counter`() {
        val (month, _) = UsageMath.accumulate("2026-12", -500L, "2026-12", 30L)
        assertEquals(30L, month)
    }
}

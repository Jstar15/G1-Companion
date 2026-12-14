package com.jstar.g1companion.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiTeleprompterSpeedTest {

    @Test
    fun `normal speed preserves base hold time`() {
        assertEquals(800L, G1DisplayManager.computeAiHoldMs(baseHoldMs = 800L, aiSpeed = 1.0f))
        assertEquals(1500L, G1DisplayManager.computeAiHoldMs(baseHoldMs = 1500L, aiSpeed = 1.0f))
    }

    @Test
    fun `slower speed increases hold time and faster speed decreases hold time`() {
        val base = 800L
        val slower = G1DisplayManager.computeAiHoldMs(baseHoldMs = base, aiSpeed = 0.5f)
        val normal = G1DisplayManager.computeAiHoldMs(baseHoldMs = base, aiSpeed = 1.0f)
        val faster = G1DisplayManager.computeAiHoldMs(baseHoldMs = base, aiSpeed = 2.0f)

        assertEquals(1600L, slower)
        assertEquals(800L, normal)
        assertEquals(400L, faster)
        assertTrue(slower > normal && normal > faster)
    }

    @Test
    fun `out-of-range speeds clamp safely within floor and ceiling`() {
        val tooFast = G1DisplayManager.computeAiHoldMs(baseHoldMs = 400L, aiSpeed = 10.0f)
        val tooSlow = G1DisplayManager.computeAiHoldMs(baseHoldMs = 3000L, aiSpeed = 0.1f, readPaceMultiplier = 2.0f)

        assertEquals(250L, tooFast)
        assertEquals(4500L, tooSlow)
    }
}

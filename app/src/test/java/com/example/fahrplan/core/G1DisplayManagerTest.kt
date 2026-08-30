package com.example.fahrplan.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Test

class G1DisplayManagerTest {

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val displayManager = G1DisplayManager(testScope)

    @Test
    fun testShortTextMinDisplayTime() {
        val delayMs = displayManager.calculateBitmapDisplayDelayMs("สวัสดี")
        // 800 + (6 * 50) = 1100ms
        assertEquals(1100L, delayMs)
    }

    @Test
    fun testEmptyOrBlankTextMinDisplayTime() {
        val delayMs = displayManager.calculateBitmapDisplayDelayMs("   ")
        // 800 + (0 * 50) = 800ms
        assertEquals(800L, delayMs)
    }

    @Test
    fun testMediumTextDisplayTime() {
        val text = "สวัสดีครับ วันนี้ทานอะไรหรือยัง" // 31 chars
        val delayMs = displayManager.calculateBitmapDisplayDelayMs(text)
        // 800 + (31 * 50) = 2350ms
        assertEquals(2350L, delayMs)
    }

    @Test
    fun testLongTextDisplayTime() {
        val text = "สวัสดีครับ ยินดีที่ได้รู้จักครับ วันนี้อากาศดีมากเลยครับ" // 56 chars
        val delayMs = displayManager.calculateBitmapDisplayDelayMs(text)
        // 800 + (56 * 50) = 3600ms
        assertEquals(3600L, delayMs)
    }

    @Test
    fun testVeryLongTextCappedAtMax() {
        val longText = "a".repeat(120) // 120 chars -> 800 + 6000 = 6800ms -> capped at 5000ms
        val delayMs = displayManager.calculateBitmapDisplayDelayMs(longText)
        assertEquals(5000L, delayMs)
    }
}

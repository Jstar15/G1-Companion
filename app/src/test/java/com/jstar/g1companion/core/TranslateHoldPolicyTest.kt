package com.jstar.g1companion.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The hold budget decides how long a translation stays visible before the HUD blanks for battery.
 * It has to be generous for dense scripts and never so short that a line vanishes mid-read.
 */
class TranslateHoldPolicyTest {

    @Test
    fun `short line still gets the minimum visible time`() {
        // "Yeah." is 5 non-space chars: 1800 + 600 = 2400 -> clamped up to the 4 s floor.
        assertEquals(TranslateHoldPolicy.MIN_MS, TranslateHoldPolicy.holdMsFor("Yeah."))
    }

    @Test
    fun `longer text holds longer`() {
        val short = TranslateHoldPolicy.holdMsFor("Good morning")
        val medium = TranslateHoldPolicy.holdMsFor("a".repeat(40))
        val long = TranslateHoldPolicy.holdMsFor("a".repeat(90))
        assertTrue("40 chars must outlast 12", medium > short)
        assertTrue("90 chars must outlast 40", long > medium)
        assertEquals(1_800L + 40 * 120L, medium)
        assertEquals(1_800L + 90 * 120L, long)
    }

    @Test
    fun `dense scripts get more time per glyph`() {
        val text = "a".repeat(50)
        val latin = TranslateHoldPolicy.holdMsFor(text, complexScript = false)
        val complex = TranslateHoldPolicy.holdMsFor(text, complexScript = true)
        assertTrue("bitmap/Thai/CJK line must hold longer than the same length in Latin", complex > latin)
        assertEquals(1_800L + 50 * 220L, complex)
    }

    @Test
    fun `read pace multiplier scales the budget`() {
        // 60 chars -> 1800 + 7200 = 9000 ms; scaled values stay inside the 4 s..20 s window.
        val text = "a".repeat(60)
        assertEquals(9_000L, TranslateHoldPolicy.holdMsFor(text, readPaceMultiplier = 1.0f))
        assertEquals(4_500L, TranslateHoldPolicy.holdMsFor(text, readPaceMultiplier = 0.5f))
        assertEquals(18_000L, TranslateHoldPolicy.holdMsFor(text, readPaceMultiplier = 2.0f))
    }

    @Test
    fun `budget never exceeds the battery ceiling`() {
        val huge = "a".repeat(400)
        assertEquals(TranslateHoldPolicy.MAX_MS, TranslateHoldPolicy.holdMsFor(huge))
        assertEquals(
            TranslateHoldPolicy.MAX_MS,
            TranslateHoldPolicy.holdMsFor(huge, readPaceMultiplier = 3.0f, complexScript = true)
        )
    }

    @Test
    fun `whitespace does not inflate the budget`() {
        assertEquals(
            TranslateHoldPolicy.holdMsFor("abcdef"),
            TranslateHoldPolicy.holdMsFor("a b\nc  d\te f")
        )
    }

    @Test
    fun `empty text still yields the minimum`() {
        assertEquals(TranslateHoldPolicy.MIN_MS, TranslateHoldPolicy.holdMsFor(""))
    }
}

package com.jstar.g1companion.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslateHudBufferTest {

    @Test
    fun `appends consecutive snippets while they fit in 3 lines`() {
        val buf = TranslateHudBuffer(maxLines = 3, silenceResetMs = 4500L)

        val u1 = buf.push("that you struggle", maxCharsPerLine = 33, nowMs = 1_000L)
        assertFalse(u1.appended)
        assertEquals("that you struggle", u1.textToDisplay)

        val u2 = buf.push("with the finances", maxCharsPerLine = 33, nowMs = 2_000L)
        assertTrue(u2.appended)
        assertEquals("that you struggle with the finances", u2.textToDisplay.replace("\n", " "))
        assertTrue(u2.textToDisplay.lines().size <= 3)

        val u3 = buf.push("obviously, but we kept going", maxCharsPerLine = 33, nowMs = 3_000L)
        assertTrue(u3.appended)
        assertTrue(u3.textToDisplay.lines().size <= 3)
    }

    @Test
    fun `starts a fresh page cleanly when appending would exceed 3 lines`() {
        val buf = TranslateHudBuffer(maxLines = 3, silenceResetMs = 4500L)

        buf.push("This is a fairly long first chunk that takes up two lines easily on glasses", maxCharsPerLine = 30, nowMs = 1_000L)
        val overflow = buf.push("and this next piece pushes past three lines total", maxCharsPerLine = 30, nowMs = 2_000L)

        assertFalse(overflow.appended)
        assertFalse(overflow.textToDisplay.contains("fairly long first"))
        assertTrue(overflow.textToDisplay.contains("next piece"))
        assertTrue(overflow.textToDisplay.lines().size <= 3)
    }

    @Test
    fun `starts a fresh page after silence timeout`() {
        val buf = TranslateHudBuffer(maxLines = 3, silenceResetMs = 4500L)

        buf.push("hello there", maxCharsPerLine = 33, nowMs = 1_000L)
        val afterSilence = buf.push("new topic", maxCharsPerLine = 33, nowMs = 6_000L)

        assertFalse(afterSilence.appended)
        assertEquals("new topic", afterSilence.textToDisplay)
    }

    @Test
    fun `forces fresh page with speaker prefix on speaker change`() {
        val buf = TranslateHudBuffer(maxLines = 3, silenceResetMs = 4500L)

        buf.push("Hello from speaker one", maxCharsPerLine = 33, nowMs = 1_000L)
        val switched = buf.push(
            newPhrase = "And now speaker two",
            maxCharsPerLine = 33,
            nowMs = 1_800L,
            forceNewPage = true,
            prefixOnNewPage = ">> "
        )

        assertFalse(switched.appended)
        assertEquals(">> And now speaker two", switched.textToDisplay)
    }
}

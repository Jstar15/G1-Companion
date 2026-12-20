package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.data.TelepromptLayout
import com.jstar.g1companion.ui2.data.TelepromptScript
import com.jstar.g1companion.ui2.data.TelepromptSort
import com.jstar.g1companion.ui2.data.TelepromptText
import com.jstar.g1companion.ui2.data.TelepromptVoiceMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelepromptVoiceMatcherTest {

    @Test
    fun `voice matcher advances smoothly when speaker reads upcoming line`() {
        val lines = listOf(
            "Welcome to G1.",
            "",
            "You're holding the first eyewear ever designed to",
            "blend stunning aesthetics, amazing wearability and",
            "useful functionality."
        )
        assertEquals(
            2,
            TelepromptVoiceMatcher.advanceLineIndex(lines, 0, "you're holding the first eyewear")
        )
        assertEquals(
            3,
            TelepromptVoiceMatcher.advanceLineIndex(lines, 2, "blend stunning aesthetics amazing")
        )
        assertEquals(
            4,
            TelepromptVoiceMatcher.advanceLineIndex(lines, 3, "and useful functionality")
        )
    }

    @Test
    fun `voice matcher ignores single common stop words and never jumps backwards`() {
        val lines = listOf(
            "Welcome to G1.",
            "The ones you'll reach for every morning",
            "No longer is being connected a choice"
        )
        // Single short word shouldn't skip ahead
        assertEquals(0, TelepromptVoiceMatcher.advanceLineIndex(lines, 0, "the"))
        // Speaking earlier line never moves backwards
        assertEquals(2, TelepromptVoiceMatcher.advanceLineIndex(lines, 2, "Welcome to G1"))
    }

    @Test
    fun `width centering pads narrowed lines and preserves blank lines and final line`() {
        val lines = listOf("Welcome to G1.", "", "Hello world")
        val full = TelepromptLayout.formatLensWindow(lines, 0, charsPerLine = 44, maxLensChars = 44)
        assertEquals("Welcome to G1.\n \nHello world\n \n \n", full)

        val narrow = TelepromptLayout.formatLensWindow(lines, 0, charsPerLine = 24, maxLensChars = 44)
        assertEquals("          Welcome to G1.\n \n          Hello world\n \n \n", narrow)
    }

    @Test
    fun `multiple blank lines before end never drop final line on glasses`() {
        val body = "Hello\n\n\n\nJjj"
        val lines = TelepromptLayout.wrapLines(body, charsPerLine = 44)
        assertEquals(listOf("Hello", "", "", "", "Jjj"), lines)

        val fromHello = TelepromptLayout.formatLensWindow(lines, startLine = 0, charsPerLine = 44)
        assertEquals("Hello\n \n \n \nJjj\n", fromHello)
        assertTrue(fromHello.endsWith("\n"))
        assertTrue(!fromHello.contains("\n\n"))

        val atEnd = TelepromptLayout.formatLensWindow(lines, startLine = lines.lastIndex, charsPerLine = 36)
        assertEquals("Jjj\n \n \n \n \n", atEnd)
    }

    @Test
    fun `proportional width wrapping prevents wide uppercase words from clipping on G1 lens`() {
        val wideText = "INTRODUCTION MARCUS AURELIUS ANTONINUS WAS BORN ON APRIL 26"
        val wrapped = TelepromptLayout.wrapLines(wideText, charsPerLine = TelepromptLayout.MAX_LENS_CHARS)
        assertTrue("Wide uppercase text must wrap cleanly into >= 2 lines", wrapped.size >= 2)
        wrapped.forEach { line ->
            assertTrue(
                "Line visual width ${TelepromptLayout.visualWidth(line)} exceeded max ${TelepromptLayout.MAX_LENS_CHARS}",
                TelepromptLayout.visualWidth(line) <= TelepromptLayout.MAX_LENS_CHARS + 0.01
            )
        }
    }

    @Test
    fun `progress percent and HMS clock format match official UI`() {
        assertEquals(0, TelepromptLayout.progressPercent(0, 10))
        assertEquals(56, TelepromptLayout.progressPercent(5, 10))
        assertEquals(100, TelepromptLayout.progressPercent(9, 10))
        assertEquals("0:01:00", TelepromptLayout.estimateClockHms(60))
        assertEquals("0:00:42", TelepromptLayout.estimateClockHms(42))
    }

    @Test
    fun `scripts sort by created time or last modified`() {
        val a = TelepromptScript(1, "a", "a", updatedAtMillis = 500L, createdAtMillis = 100L)
        val b = TelepromptScript(2, "b", "b", updatedAtMillis = 200L, createdAtMillis = 300L)
        assertEquals(listOf(1L, 2L), TelepromptText.sorted(listOf(a, b), TelepromptSort.LAST_MODIFIED).map { it.id })
        assertEquals(listOf(2L, 1L), TelepromptText.sorted(listOf(a, b), TelepromptSort.CREATED_TIME).map { it.id })
        assertTrue(TelepromptLayout.widthFractionToChars(0.40f) == TelepromptLayout.MIN_LENS_CHARS)
        assertTrue(TelepromptLayout.widthFractionToChars(1.0f) == TelepromptLayout.MAX_LENS_CHARS)
    }
}

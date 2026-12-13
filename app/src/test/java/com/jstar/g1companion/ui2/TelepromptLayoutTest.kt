package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.data.TelepromptLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelepromptLayoutTest {

    @Test
    fun `wrapping keeps words whole and respects the width`() {
        val text = "The quick brown fox jumps over the lazy dog"
        val lines = TelepromptLayout.wrapLines(text, 20)
        assertTrue(lines.all { it.length <= 20 })
        assertEquals(text, lines.joinToString(" "))
    }

    @Test
    fun `smaller character budget produces more lines - larger lens type`() {
        val text = "Welcome to G1. Put them on and see what matters when it matters."
        val few = TelepromptLayout.wrapLines(text, 24)
        val many = TelepromptLayout.wrapLines(text, 48)
        assertTrue(few.size > many.size)
    }

    @Test
    fun `explicit paragraphs stay separate`() {
        val lines = TelepromptLayout.wrapLines("first line\nsecond line", 40)
        assertEquals(listOf("first line", "second line"), lines)
    }

    @Test
    fun `blank paragraphs are preserved as empty lines`() {
        val lines = TelepromptLayout.wrapLines("a\n\nb", 20)
        assertEquals(listOf("a", "", "b"), lines)
    }

    @Test
    fun `estimate clock formats minutes and seconds`() {
        assertEquals("0:00", TelepromptLayout.estimateClock(0))
        assertEquals("0:42", TelepromptLayout.estimateClock(42))
        assertEquals("2:03", TelepromptLayout.estimateClock(123))
    }

    @Test
    fun `faster reading speeds estimate less time and scroll faster`() {
        val slow = TelepromptLayout.estimatedSeconds(300, 120)
        val fast = TelepromptLayout.estimatedSeconds(300, 240)
        assertTrue(fast < slow)
        val slowDelay = TelepromptLayout.windowDelayMillis(38, 120)
        val fastDelay = TelepromptLayout.windowDelayMillis(38, 240)
        assertTrue(fastDelay < slowDelay)
        assertTrue(fastDelay >= 1_200L)
    }
}

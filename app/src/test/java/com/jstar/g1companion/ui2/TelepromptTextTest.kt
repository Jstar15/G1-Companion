package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.data.TelepromptScript
import com.jstar.g1companion.ui2.data.TelepromptText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Title/word-count/sorting rules for the teleprompt list. */
class TelepromptTextTest {

    @Test
    fun `title comes from the first non-blank line`() {
        assertEquals("Launch script", TelepromptText.titleFrom("\n\nLaunch script\nsecond line"))
    }

    @Test
    fun `blank script is untitled`() {
        assertEquals("Untitled", TelepromptText.titleFrom("   \n\n "))
    }

    @Test
    fun `long first line is clipped with an ellipsis`() {
        val title = TelepromptText.titleFrom("word ".repeat(20))
        assertEquals(40, title.length)
        assertTrue(title.endsWith("\u2026"))
    }

    @Test
    fun `word count ignores extra whitespace`() {
        assertEquals(4, TelepromptText.wordCount("one  two\nthree\tfour"))
    }

    @Test
    fun `scripts sort newest first`() {
        val a = TelepromptScript(1, "a", "a", 100L)
        val b = TelepromptScript(2, "b", "b", 300L)
        val c = TelepromptScript(3, "c", "c", 200L)
        assertEquals(listOf(2L, 3L, 1L), TelepromptText.sorted(listOf(a, b, c)).map { it.id })
    }
}

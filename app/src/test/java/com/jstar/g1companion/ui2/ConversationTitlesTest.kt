package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.data.ConversationTitles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Title derivation for assistant history rows. */
class ConversationTitlesTest {

    @Test
    fun `first user line becomes the row title`() {
        assertEquals(
            "What's the capital of Japan?",
            ConversationTitles.fromFirstUserLine("What's the capital of Japan?")
        )
    }

    @Test
    fun `whitespace and newlines collapse`() {
        assertEquals("hello there friend", ConversationTitles.fromFirstUserLine("hello   there\nfriend"))
    }

    @Test
    fun `blank input falls back to a generic label`() {
        assertEquals("Voice chat", ConversationTitles.fromFirstUserLine("   "))
    }

    @Test
    fun `long prompts are clipped with an ellipsis`() {
        val long = "a".repeat(120)
        val title = ConversationTitles.fromFirstUserLine(long)
        assertEquals(60, title.length)
        assertTrue(title.endsWith("…"))
    }
}

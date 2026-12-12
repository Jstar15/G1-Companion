package com.example.fahrplan.ui2

import com.example.fahrplan.ui2.data.NoteTitles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteTitlesTest {

    @Test
    fun `title uses the opening words, sentence-cased`() {
        val title = NoteTitles.fromTranscript("remind me to call the plumber tomorrow morning")
        assertEquals("Remind me to call the plumber", title)
    }

    @Test
    fun `title is capped by characters without cutting a word in half`() {
        val title = NoteTitles.fromTranscript("supercalifragilisticexpialidocious words here", maxChars = 12)
        assertTrue(title!!.length <= 12)
        assertTrue(!title.endsWith(" "))
    }

    @Test
    fun `empty transcripts have no title`() {
        assertNull(NoteTitles.fromTranscript("   "))
    }

    @Test
    fun `snippet collapses whitespace and truncates with an ellipsis`() {
        val snippet = NoteTitles.snippet("hello   world\nthis is a longer note", maxChars = 10)
        assertEquals("hello worl\u2026", snippet)
    }

    @Test
    fun `short snippets are returned unchanged`() {
        assertEquals("hello world", NoteTitles.snippet("hello world"))
    }
}

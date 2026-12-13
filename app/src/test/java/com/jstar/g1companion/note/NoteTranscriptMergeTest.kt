package com.jstar.g1companion.note

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The final phrases and the live transcript each cover different spans of a long note.
 *
 * The old code picked whichever string was longer, so one of the two was always dropped.
 */
class NoteTranscriptMergeTest {

    private fun merge(collected: String, live: String): String =
        NoteTranscriber.mergeTranscripts(collected, live)

    @Test
    fun `one empty side returns the other`() {
        assertEquals("hello", merge("hello", ""))
        assertEquals("hello", merge("", "hello"))
        assertEquals("", merge("", ""))
    }

    @Test
    fun `identical transcripts are not duplicated`() {
        assertEquals("hello world", merge("hello world", "hello world"))
    }

    @Test
    fun `live transcript that extends the finals wins`() {
        assertEquals("hello world again", merge("hello world", "hello world again"))
    }

    @Test
    fun `finals that extend the live transcript win`() {
        assertEquals("hello world again", merge("hello world again", "hello world"))
    }

    @Test
    fun `disjoint spans are concatenated instead of one being dropped`() {
        assertEquals("first half second half", merge("first half", "second half"))
    }

    @Test
    fun `containment keeps the longer transcript`() {
        assertEquals("a b c d", merge("a b c d", "b c"))
    }
}

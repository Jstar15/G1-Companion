package com.jstar.g1companion.translator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every pair below is taken from a real Pixel 7 log where a short ASR chunk made gpt-4.1-mini
 * restate the previous line before translating the new fragment, so the same sentence rendered
 * twice in a row in the live translation panel.
 */
class TranslationDeduperTest {

    @Test
    fun `whole previous line echoed with a rewritten opening is stripped`() {
        val previous = "There are different names for this."
        val current = "There's different names for this. We'll go into the tradition."
        assertEquals("We'll go into the tradition.", TranslationDeduper.stripLeadingRepeat(previous, current))
    }

    @Test
    fun `tail sentence of a long previous line is stripped`() {
        val previous = "There's different names for this. We'll go into the tradition."
        val current = "We'll go into the tradition in depth throughout the series"
        assertEquals(
            "in depth throughout the series",
            TranslationDeduper.stripLeadingRepeat(previous, current)
        )
    }

    @Test
    fun `comma fragment repeat is stripped`() {
        assertEquals(
            "spiritual,",
            TranslationDeduper.stripLeadingRepeat("The universe is conscious,", "The universe is conscious, spiritual,")
        )
    }

    @Test
    fun `growing sentence keeps only the new tail`() {
        assertEquals(
            "and intentional.",
            TranslationDeduper.stripLeadingRepeat(
                "The universe is conscious, spiritual,",
                "The universe is conscious, spiritual, and intentional."
            )
        )
    }

    @Test
    fun `pure repeat yields no displayable text`() {
        assertNull(TranslationDeduper.dedupeForDisplay("The universe is conscious,", "The universe is conscious,"))
        assertNull(TranslationDeduper.dedupeForDisplay("Yeah.", "Yeah."))
        assertEquals("", TranslationDeduper.stripLeadingRepeat("Yeah.", "Yeah."))
    }

    @Test
    fun `genuinely new sentence is untouched`() {
        val previous = "We call this the Hermetic tradition"
        val current = "Spiritual"
        assertEquals(current, TranslationDeduper.stripLeadingRepeat(previous, current))
    }

    @Test
    fun `unrelated long sentence is untouched`() {
        val previous = "The universe is conscious and intentional"
        val current = "Mystics have understood this for thousands of years"
        assertEquals(current, TranslationDeduper.stripLeadingRepeat(previous, current))
    }

    @Test
    fun `short filler words never count as an echo`() {
        assertEquals("and then we left", TranslationDeduper.stripLeadingRepeat("and", "and then we left"))
        assertEquals("so", TranslationDeduper.stripLeadingRepeat("yeah so", "so"))
    }

    @Test
    fun `thai translation without spaces is not mangled`() {
        // "จักรวาลคือจิตสำนึก" + "และตั้งใจ" — written as escapes so the case cannot depend on the
        // compiler's source encoding.
        val previous = "\u0E08\u0E31\u0E01\u0E23\u0E27\u0E32\u0E25\u0E04\u0E37\u0E2D\u0E08\u0E34\u0E15\u0E2A\u0E33\u0E19\u0E36\u0E01"
        val current = previous + "\u0E41\u0E25\u0E30\u0E15\u0E31\u0E49\u0E07\u0E43\u0E08"
        // A space-less Thai string is a single token, so it must pass through unchanged rather than
        // have characters chopped off.
        assertEquals(current, TranslationDeduper.stripLeadingRepeat(previous, current))
    }

    @Test
    fun `duplicate detection normalises case and punctuation`() {
        assertTrue(TranslationDeduper.isDuplicate("Hello, there.", "hello there"))
        assertFalse(TranslationDeduper.isDuplicate("Hello there", "Hello there friend"))
        assertFalse(TranslationDeduper.isDuplicate("", "Hello"))
    }

    @Test
    fun `hyphenated words still allow echo stripping`() {
        // normalize() used to split "well-known" into two tokens while the original text kept one
        // word, so the word counts disagreed and the echo was never stripped.
        assertEquals(
            "continues here",
            TranslationDeduper.stripLeadingRepeat(
                "The well-known tradition",
                "The well-known tradition continues here"
            )
        )
    }
}

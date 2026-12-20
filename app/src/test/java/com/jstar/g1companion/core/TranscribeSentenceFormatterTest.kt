package com.jstar.g1companion.core

import org.junit.Assert.assertEquals
import org.junit.Test

class TranscribeSentenceFormatterTest {

    @Test
    fun `keeps active sentence intact while speaking and when sentence just finished`() {
        assertEquals(
            "Hello how are you doing today",
            TranscribeSentenceFormatter.extractActiveSentence("Hello how are you doing today")
        )
        // Finished sentence with nothing after it stays visible so the user can finish reading
        assertEquals(
            "Hello how are you doing today?",
            TranscribeSentenceFormatter.extractActiveSentence("Hello how are you doing today?")
        )
    }

    @Test
    fun `wipes finished sentence and starts fresh once a new sentence begins`() {
        assertEquals(
            "I am walking to the park",
            TranscribeSentenceFormatter.extractActiveSentence(
                "Hello how are you? I am walking to the park"
            )
        )
        assertEquals(
            "Third sentence here",
            TranscribeSentenceFormatter.extractActiveSentence(
                "First sentence. Second one! Third sentence here"
            )
        )
        assertEquals(
            "Next CJK sentence",
            TranscribeSentenceFormatter.extractActiveSentence("前の文です。Next CJK sentence")
        )
    }

    @Test
    fun `does not split on decimals or common abbreviations`() {
        assertEquals(
            "It costs 3.50 pounds today",
            TranscribeSentenceFormatter.extractActiveSentence("It costs 3.50 pounds today")
        )
        assertEquals(
            "Dr. Smith will arrive soon",
            TranscribeSentenceFormatter.extractActiveSentence("Dr. Smith will arrive soon")
        )
    }

    @Test
    fun `formats 4-line top-anchored parts and flips cleanly to fresh page past 4 lines`() {
        // 1-line sentence starts at Row 1 and wipes rows 2..4 with spaces
        val single = TranscribeSentenceFormatter.formatFourLineParts(listOf("New sentence"))
        assertEquals("New sentence\n \n", single.first)
        assertEquals(" \n \n", single.second)

        // 3-line sentence fills rows 1..3 cleanly without shifting Row 1
        val three = TranscribeSentenceFormatter.formatFourLineParts(listOf("Line 1", "Line 2", "Line 3"))
        assertEquals("Line 1\nLine 2\n", three.first)
        assertEquals("Line 3\n \n", three.second)

        // 5-line run-on sentence flips cleanly to a fresh page starting at Row 1 (no line-by-line scroll)
        val five = TranscribeSentenceFormatter.formatFourLineParts(
            listOf("Line 1", "Line 2", "Line 3", "Line 4", "Line 5")
        )
        assertEquals("Line 5\n \n", five.first)
        assertEquals(" \n \n", five.second)
    }
}

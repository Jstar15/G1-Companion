package com.jstar.g1companion.utils.textstabilizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Walkie Talkie feeds each recognised segment through the same strategies the Translate page uses
 * (via TranscriptStabilizer). This repeats the stabilizer's commit-then-reevaluate-the-remainder loop.
 */
class WalkieChunkingTest {
    private fun chunk(lang: String, text: String): List<String> {
        val strategy = ChunkingStrategyFactory.getStrategy(lang, 350L)
        val out = mutableListOf<String>()
        var rest = text
        while (rest.isNotBlank()) {
            val r = strategy.evaluate(rest) ?: break
            out += r.toCommit
            rest = r.remainder
        }
        if (rest.isNotBlank()) out += rest.trim() // the debounce flush of the unfinished tail
        return out
    }

    @Test fun englishSplitsIntoSentences() {
        val chunks = chunk("en", "Hello how are you today. I am fine, thanks for asking. What about you?")
        assertEquals("Hello how are you today.", chunks.first())
        assertTrue("expected several chunks: $chunks", chunks.size >= 3)
        assertEquals("What about you?", chunks.last())
    }

    @Test fun thaiSplitsOnSpacesAndPunctuation() {
        val chunks = chunk("th", "สวัสดีครับ วันนี้อากาศดีมาก ไปเที่ยวกันไหม")
        assertEquals(listOf("สวัสดีครับ", "วันนี้อากาศดีมาก", "ไปเที่ยวกันไหม"), chunks)
    }
}

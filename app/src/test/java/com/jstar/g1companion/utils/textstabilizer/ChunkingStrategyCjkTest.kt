package com.jstar.g1companion.utils.textstabilizer

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Language routing for the text stabilizer.
 *
 * Everything except Thai and English used to be routed to the English strategy, which splits on
 * English connectives and does not understand `。！？`, so CJK output was chunked wrongly (and
 * `StandardChunkingStrategy` was dead code).
 */
class ChunkingStrategyCjkTest {

    @Test
    fun `thai and english keep their dedicated strategies`() {
        assertTrue(ChunkingStrategyFactory.getStrategy("th") is ThaiChunkingStrategy)
        assertTrue(ChunkingStrategyFactory.getStrategy("th-TH") is ThaiChunkingStrategy)
        assertTrue(ChunkingStrategyFactory.getStrategy("en") is EnglishChunkingStrategy)
        assertTrue(ChunkingStrategyFactory.getStrategy("en-US") is EnglishChunkingStrategy)
    }

    @Test
    fun `cjk and other languages use the standard strategy`() {
        listOf("ja", "ja-JP", "zh", "zh-CN", "ko", "fr", "de", "es", "it", "ru", "hi").forEach { code ->
            assertTrue(
                "$code should use StandardChunkingStrategy",
                ChunkingStrategyFactory.getStrategy(code) is StandardChunkingStrategy
            )
        }
    }

    @Test
    fun `empty language code still yields a usable strategy`() {
        assertNotNull(ChunkingStrategyFactory.getStrategy(""))
    }

    @Test
    fun `japanese sentence punctuation commits a chunk`() {
        val strategy = ChunkingStrategyFactory.getStrategy("ja", timeoutMs = 1_000L)
        val result = strategy.evaluate("\u3053\u3093\u306b\u3061\u306f\u3002\u304a\u5143\u6c17\u3067\u3059\u304b\u3002")
        assertNotNull(result)
        assertTrue(result!!.toCommit.endsWith("\u3002"))
    }

    @Test
    fun `chinese full-width exclamation commits a chunk`() {
        val strategy = ChunkingStrategyFactory.getStrategy("zh", timeoutMs = 1_000L)
        val result = strategy.evaluate("\u4f60\u597d\uff01\u6211\u5f88\u597d\u3002")
        assertNotNull(result)
        assertTrue(result!!.toCommit.endsWith("\uff01"))
    }
}

package com.jstar.g1companion.transcribe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.FloatBuffer

class LanguagePairHeadTest {
    private fun logisticJson(dim: Int, w: Float, bias: Float) =
        """{"languages":["th","en"],"positive":"th","type":"logistic","bias":$bias,
           "mean":[${List(dim) { 0 }.joinToString()}],"std":[${List(dim) { 1 }.joinToString()}],
           "weights":[${List(dim) { w }.joinToString()}]}"""

    @Test fun logisticProbabilitiesSumToOneAndFollowSign() {
        val head = LanguagePairHead.fromJson(logisticJson(4, 1f, 0f))
        val th = head.probabilities(floatArrayOf(1f, 1f, 1f, 1f))
        val en = head.probabilities(floatArrayOf(-1f, -1f, -1f, -1f))
        assertEquals(1f, th.values.sum(), 1e-5f)
        assertTrue(th.getValue("th") > 0.9f)
        assertTrue(en.getValue("en") > 0.9f)
    }

    @Test fun coversExactPairInEitherOrder() {
        val head = LanguagePairHead.fromJson(logisticJson(2, 1f, 0f))
        assertTrue(head.covers(listOf("en", "th")))
        assertTrue(!head.covers(listOf("en", "es")))
    }

    @Test fun poolsKThenVOverValidFramesOnly() {
        val total = 4 * 1500 * 384
        val k = FloatBuffer.wrap(FloatArray(total) { 1f })
        val v = FloatBuffer.wrap(FloatArray(total) { 2f })
        // Poison the padding region so it would change the mean if it were included.
        for (l in 0 until 4) for (t in 10 until 1500) for (d in 0 until 384) k.put((l * 1500 + t) * 384 + d, 100f)
        val f = LanguagePairHead.pool(k, v, 10)
        assertEquals(3072, f.size)
        assertEquals(1f, f[0], 1e-6f)
        assertEquals(1f, f[1535], 1e-6f)
        assertEquals(2f, f[1536], 1e-6f)
        assertEquals(2f, f[3071], 1e-6f)
    }

    @Test fun validFramesCoverClipAndCap() {
        assertEquals(50, LanguagePairHead.validFrames(16_000))
        assertEquals(1500, LanguagePairHead.validFrames(16_000 * 40))
    }
}

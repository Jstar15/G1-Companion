package com.jstar.g1companion.transcribe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpokenLanguageClassifierTest {
    private fun pcm(vararg v: Int): ByteArray =
        ByteArray(v.size * 2).also { b -> v.forEachIndexed { i, x -> b[i * 2] = x.toByte(); b[i * 2 + 1] = (x shr 8).toByte() } }

    @Test fun downsamples48kTo16kByAveraging() {
        val src = pcm(*IntArray(48) { 16384 })
        val out = SpokenLanguageClassifier.toMono16k(src, 48_000)!!
        assertEquals(16, out.size)
        assertEquals(0.5f, out[0], 1e-4f)
    }

    @Test fun rejectsEmptyOrLowRateInput() {
        assertNull(SpokenLanguageClassifier.toMono16k(ByteArray(0), 48_000))
        assertNull(SpokenLanguageClassifier.toMono16k(pcm(1, 2, 3), 8_000))
    }

    @Test fun keepsOnlyMostRecentEightSeconds() {
        val out = SpokenLanguageClassifier.toMono16k(ByteArray(48_000 * 2 * 12), 48_000)!!
        assertEquals(16_000 * 8, out.size)
    }
}

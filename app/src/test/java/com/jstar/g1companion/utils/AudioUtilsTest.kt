package com.jstar.g1companion.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AudioUtilsTest {

    private fun pcm(vararg samples: Short): ByteArray {
        val out = ByteArray(samples.size * 2)
        samples.forEachIndexed { i, s ->
            out[i * 2] = (s.toInt() and 0xFF).toByte()
            out[i * 2 + 1] = ((s.toInt() ushr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun sampleAt(pcm: ByteArray, index: Int): Short {
        val lo = pcm[index * 2].toInt() and 0xFF
        val hi = (pcm[index * 2 + 1].toInt() and 0xFF) shl 8
        return (hi or lo).toShort()
    }

    @Test
    fun `soft limiter keeps small playback signal linear`() {
        val input = pcm(1000, -1000)
        val out = AudioUtils.applyGainSoftLimit(input, 1.5f)
        assertEquals(1000 * 1.5f, sampleAt(out, 0).toFloat(), 1f)
        assertEquals(-1000 * 1.5f, sampleAt(out, 1).toFloat(), 1f)
    }

    @Test
    fun `soft limiter never hard-clips a loud sample`() {
        val out = AudioUtils.applyGainSoftLimit(pcm(30000, -30000), 3.0f)
        assertTrue(abs(sampleAt(out, 0).toInt()) < 32767)
        assertTrue(abs(sampleAt(out, 1).toInt()) < 32767)
        // Still loud: the soft knee should not collapse the note.
        assertTrue(abs(sampleAt(out, 0).toInt()) > 25000)
    }

    @Test
    fun `soft limiter preserves byte length`() {
        val input = pcm(0, 100, -100, 30000)
        assertEquals(input.size, AudioUtils.applyGainSoftLimit(input, 3.0f).size)
    }
}

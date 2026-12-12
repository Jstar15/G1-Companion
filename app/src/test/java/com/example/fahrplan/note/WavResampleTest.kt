package com.example.fahrplan.note

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WavResampleTest {

    private fun pcm(vararg samples: Short): ByteArray {
        val buffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { buffer.putShort(it) }
        return buffer.array()
    }

    @Test
    fun `48k audio passes through untouched`() {
        val input = pcm(1, 2, 3)
        assertTrue(WavPcm.resampleTo48k(input, 48_000).contentEquals(input))
    }

    @Test
    fun `24k audio doubles the sample count`() {
        val input = pcm(0, 1000, 2000, 3000)
        val output = WavPcm.resampleTo48k(input, 24_000)
        assertEquals(input.size * 2, output.size)
    }

    @Test
    fun `16k audio triples the sample count`() {
        val input = pcm(100, 200, 300)
        val output = WavPcm.resampleTo48k(input, 16_000)
        assertEquals(input.size * 3, output.size)
    }

    @Test
    fun `resampling preserves the first sample`() {
        val input = pcm(1234, 5678, 9012, 3456)
        val output = WavPcm.resampleTo48k(input, 22_050)
        val first = ByteBuffer.wrap(output).order(ByteOrder.LITTLE_ENDIAN).short
        assertEquals(1234.toShort(), first)
    }
}

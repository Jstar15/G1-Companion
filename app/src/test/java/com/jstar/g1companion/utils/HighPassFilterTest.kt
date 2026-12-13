package com.jstar.g1companion.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class HighPassFilterTest {

    @Test
    fun testLowFrequencyAttenuation() {
        val filter = HighPassFilter(cutoffHz = 80.0f, sampleRate = 48000.0f)
        val sampleRate = 48000
        val frequency = 30.0 // 30 Hz sub-bass rumble
        val durationSec = 0.5
        val totalSamples = (sampleRate * durationSec).toInt()

        val pcm = ByteArray(totalSamples * 2)
        val amplitude = 20000.0

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val sampleVal = (amplitude * sin(2.0 * Math.PI * frequency * t)).toInt().toShort()
            pcm[i * 2] = (sampleVal.toInt() and 0xFF).toByte()
            pcm[i * 2 + 1] = ((sampleVal.toInt() ushr 8) and 0xFF).toByte()
        }

        val filteredPcm = filter.process(pcm)

        // Measure peak amplitude in second half of filtered signal (after transient settling)
        var maxFiltered = 0
        for (i in (totalSamples / 2) until totalSamples) {
            val low = filteredPcm[i * 2].toInt() and 0xFF
            val high = filteredPcm[i * 2 + 1].toInt() shl 8
            val sampleVal = abs((high or low).toShort().toInt())
            if (sampleVal > maxFiltered) maxFiltered = sampleVal
        }

        // 30 Hz should be attenuated significantly compared to original 20000 amplitude
        assertTrue("Expected 30Hz amplitude ($maxFiltered) to be < 5000", maxFiltered < 5000)
    }

    @Test
    fun testHighFrequencyPass() {
        val filter = HighPassFilter(cutoffHz = 80.0f, sampleRate = 48000.0f)
        val sampleRate = 48000
        val frequency = 1000.0 // 1 kHz audio signal
        val durationSec = 0.5
        val totalSamples = (sampleRate * durationSec).toInt()

        val pcm = ByteArray(totalSamples * 2)
        val amplitude = 20000.0

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val sampleVal = (amplitude * sin(2.0 * Math.PI * frequency * t)).toInt().toShort()
            pcm[i * 2] = (sampleVal.toInt() and 0xFF).toByte()
            pcm[i * 2 + 1] = ((sampleVal.toInt() ushr 8) and 0xFF).toByte()
        }

        val filteredPcm = filter.process(pcm)

        var maxFiltered = 0
        for (i in (totalSamples / 2) until totalSamples) {
            val low = filteredPcm[i * 2].toInt() and 0xFF
            val high = filteredPcm[i * 2 + 1].toInt() shl 8
            val sampleVal = abs((high or low).toShort().toInt())
            if (sampleVal > maxFiltered) maxFiltered = sampleVal
        }

        // 1 kHz should pass with minimal attenuation (> 18000)
        assertTrue("Expected 1kHz amplitude ($maxFiltered) to be >= 18000", maxFiltered >= 18000)
    }

    @Test
    fun testReset() {
        val filter = HighPassFilter(cutoffHz = 80.0f, sampleRate = 48000.0f)
        val pcm = ByteArray(100) { 100.toByte() }
        filter.process(pcm)
        filter.reset()

        val emptyPcm = ByteArray(0)
        val res = filter.process(emptyPcm)
        assertEquals(0, res.size)
    }
}

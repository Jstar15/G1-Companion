package com.jstar.g1companion.utils

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Stateful 2nd-order Biquad Butterworth High-Pass Filter operating on 16-bit PCM (little-endian) audio.
 * Removes low-frequency rumble, wind noise, and handling noise below the cutoff frequency [cutoffHz].
 * Maintains state across chunk processing calls to avoid clicks/pops.
 */
class HighPassFilter(
    private val cutoffHz: Float = 80.0f,
    private val sampleRate: Float = 48000.0f
) {
    private var b0: Double = 0.0
    private var b1: Double = 0.0
    private var b2: Double = 0.0
    private var a1: Double = 0.0
    private var a2: Double = 0.0

    private var x1: Double = 0.0
    private var x2: Double = 0.0
    private var y1: Double = 0.0
    private var y2: Double = 0.0

    init {
        calculateCoefficients()
    }

    private fun calculateCoefficients() {
        val w0 = 2.0 * Math.PI * cutoffHz / sampleRate
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val q = 1.0 / sqrt(2.0) // Butterworth maximally flat response
        val alpha = sinW0 / (2.0 * q)

        val b0Raw = (1.0 + cosW0) / 2.0
        val b1Raw = -(1.0 + cosW0)
        val b2Raw = (1.0 + cosW0) / 2.0
        val a0Raw = 1.0 + alpha
        val a1Raw = -2.0 * cosW0
        val a2Raw = 1.0 - alpha

        b0 = b0Raw / a0Raw
        b1 = b1Raw / a0Raw
        b2 = b2Raw / a0Raw
        a1 = a1Raw / a0Raw
        a2 = a2Raw / a0Raw
    }

    /**
     * Resets the filter internal state variables to zero.
     * Call this when starting a new recording or audio stream session.
     */
    fun reset() {
        x1 = 0.0
        x2 = 0.0
        y1 = 0.0
        y2 = 0.0
    }

    /**
     * Processes a 16-bit PCM little-endian byte array and returns the filtered output.
     */
    fun process(pcm: ByteArray): ByteArray {
        if (pcm.isEmpty()) return pcm

        val output = ByteArray(pcm.size)
        val sampleCount = pcm.size / 2

        for (i in 0 until sampleCount) {
            val byteIdx = i * 2
            val low = pcm[byteIdx].toInt() and 0xFF
            val high = pcm[byteIdx + 1].toInt() shl 8
            val sample = (high or low).toShort().toDouble()

            val x0 = sample
            val y0 = b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2

            x2 = x1
            x1 = x0
            y2 = y1
            y1 = y0

            val clamped = when {
                y0 > Short.MAX_VALUE -> Short.MAX_VALUE
                y0 < Short.MIN_VALUE -> Short.MIN_VALUE
                else -> y0.toInt().toShort()
            }

            output[byteIdx] = (clamped.toInt() and 0xFF).toByte()
            output[byteIdx + 1] = ((clamped.toInt() ushr 8) and 0xFF).toByte()
        }

        return output
    }
}

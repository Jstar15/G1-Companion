package com.jstar.g1companion.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Ultra-fast (<0.05 ms/frame) pure-Kotlin 3-stage biquad Vocal Presence EQ @ 48 kHz
 * specifically designed to isolate Thai speech formants from background drama music & cafe wash:
 *   1. 200 Hz 2nd-order Butterworth High-Pass (cuts bass, cello, drums, AC/traffic rumble)
 *   2. 3,800 Hz 2nd-order Butterworth Low-Pass (cuts violin shimmer, cymbals, high-freq hiss)
 *   3. 2,200 Hz Peaking Presence Shelf (+3.5 dB, Q=1.0) to lift Thai consonant clarity (ส/ห/ฟ/ช/ท)
 */
class VocalPresenceEqFilter(
    sampleRate: Double = 48_000.0,
    presenceGainDb: Double = 3.5
) {
    private class Biquad(
        private val b0: Double,
        private val b1: Double,
        private val b2: Double,
        private val a1: Double,
        private val a2: Double
    ) {
        private var z1 = 0.0
        private var z2 = 0.0

        fun reset() {
            z1 = 0.0
            z2 = 0.0
        }

        fun processSample(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    private val hpf200: Biquad = designHighPass(sampleRate, 200.0, 0.70710678)
    private val lpf3800: Biquad = designLowPass(sampleRate, 3800.0, 0.70710678)
    private val presence2200: Biquad = designPeakingEq(sampleRate, 2200.0, 1.0, presenceGainDb)

    fun reset() {
        hpf200.reset()
        lpf3800.reset()
        presence2200.reset()
    }

    /** Processes 16-bit LE mono PCM @ 48 kHz with wet/dry [mix] in [0f, 1f]. */
    fun process(pcm16Le: ByteArray, mix: Float = 1.0f): ByteArray {
        val m = mix.coerceIn(0f, 1f)
        if (m <= 0.01f || pcm16Le.size < 2) return pcm16Le
        val out = ByteArray(pcm16Le.size)
        var i = 0
        while (i + 1 < pcm16Le.size) {
            val lo = pcm16Le[i].toInt() and 0xFF
            val hi = pcm16Le[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toDouble() / 32768.0
            val eq = presence2200.processSample(lpf3800.processSample(hpf200.processSample(sample)))
            val blended = ((1.0 - m) * sample + m * eq).coerceIn(-1.0, 1.0)
            val s16 = (blended * 32767.0).toInt().coerceIn(-32768, 32767)
            out[i] = (s16 and 0xFF).toByte()
            out[i + 1] = ((s16 shr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    companion object {
        private fun designHighPass(sr: Double, freq: Double, q: Double): Biquad {
            val w0 = 2.0 * PI * freq / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            return Biquad(
                b0 = ((1.0 + cosW0) / 2.0) / a0,
                b1 = -(1.0 + cosW0) / a0,
                b2 = ((1.0 + cosW0) / 2.0) / a0,
                a1 = (-2.0 * cosW0) / a0,
                a2 = (1.0 - alpha) / a0
            )
        }

        private fun designLowPass(sr: Double, freq: Double, q: Double): Biquad {
            val w0 = 2.0 * PI * freq / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            return Biquad(
                b0 = ((1.0 - cosW0) / 2.0) / a0,
                b1 = (1.0 - cosW0) / a0,
                b2 = ((1.0 - cosW0) / 2.0) / a0,
                a1 = (-2.0 * cosW0) / a0,
                a2 = (1.0 - alpha) / a0
            )
        }

        private fun designPeakingEq(sr: Double, freq: Double, q: Double, gainDb: Double): Biquad {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freq / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha / a
            return Biquad(
                b0 = (1.0 + alpha * a) / a0,
                b1 = (-2.0 * cosW0) / a0,
                b2 = (1.0 - alpha * a) / a0,
                a1 = (-2.0 * cosW0) / a0,
                a2 = (1.0 - alpha / a) / a0
            )
        }
    }
}

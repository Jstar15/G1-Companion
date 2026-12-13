package com.jstar.g1companion.utils

import kotlin.math.abs
import kotlin.math.tanh

object AudioUtils {

    /**
     * Applies software gain to 16-bit little-endian PCM audio data.
     * @param pcm The input PCM data.
     * @param gain The gain factor (e.g., 2.0f for +6dB).
     * @return A new ByteArray with the gain applied, or the original if gain is 1.0f.
     */
    fun applyGain(pcm: ByteArray, gain: Float): ByteArray {
        if (gain == 1.0f || pcm.isEmpty()) return pcm

        val output = ByteArray(pcm.size)
        for (i in 0 until pcm.size - 1 step 2) {
            val low = pcm[i].toInt() and 0xFF
            val high = (pcm[i + 1].toInt() and 0xFF) shl 8
            val sample = (high or low).toShort().toFloat()

            val boosted = sample * gain

            val clamped = when {
                boosted > Short.MAX_VALUE -> Short.MAX_VALUE
                boosted < Short.MIN_VALUE -> Short.MIN_VALUE
                else -> boosted.toInt().toShort()
            }

            output[i] = (clamped.toInt() and 0xFF).toByte()
            output[i + 1] = ((clamped.toInt() ushr 8) and 0xFF).toByte()
        }
        return output
    }

    /**
     * Playback-oriented gain with a transparent soft knee above 0.7 FS. Unlike [applyGain], loud
     * speech never hard-clips; normal speech stays linear, which keeps Quick Note audio natural.
     */
    fun applyGainSoftLimit(pcm: ByteArray, gain: Float): ByteArray {
        if (pcm.isEmpty()) return pcm
        val output = ByteArray(pcm.size)
        for (i in 0 until pcm.size - 1 step 2) {
            val low = pcm[i].toInt() and 0xFF
            val high = (pcm[i + 1].toInt() and 0xFF) shl 8
            val sample = (high or low).toShort().toFloat()
            val x = (sample * gain / 32768f)
            val magnitude = abs(x)
            val y = if (magnitude <= 0.7f) {
                x
            } else {
                val sign = if (x < 0f) -1f else 1f
                sign * (0.7f + 0.25f * tanh((magnitude - 0.7f) / 0.3f))
            }
            val clamped = (y * 32768f).coerceIn(Short.MIN_VALUE.toFloat(), Short.MAX_VALUE.toFloat()).toInt().toShort()
            output[i] = (clamped.toInt() and 0xFF).toByte()
            output[i + 1] = ((clamped.toInt() ushr 8) and 0xFF).toByte()
        }
        return output
    }

    /**
     * Peak amplitude of 16-bit little-endian PCM, normalised to 0..1.
     *
     * Both audio services and the Walkie controller had their own copy of this loop, so the
     * amplitude meters could drift apart.
     */
    fun computePeakAmplitude(pcm: ByteArray): Float {
        if (pcm.size < 2) return 0f
        var max = 0
        for (i in 0 until pcm.size - 1 step 2) {
            val sample = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toInt()
            val value = abs(sample)
            if (value > max) max = value
        }
        return max / 32768.0f
    }
}

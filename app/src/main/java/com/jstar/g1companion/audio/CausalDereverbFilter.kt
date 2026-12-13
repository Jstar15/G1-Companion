package com.jstar.g1companion.audio

import kotlin.math.sqrt

/**
 * Ultra-fast (<0.3 ms/frame) strictly causal late-reverb tail suppressor @ 48 kHz.
 * Works identically on Bluetooth earbuds, G1 glasses, and phone mics.
 *
 * Tracks a fast direct-speech envelope (~15 ms) against a slow late-reverb envelope (~220 ms)
 * across 10 ms sub-frames (480 samples). When energy is dominated by a decaying room-echo tail
 * (envFast < envLate), gently attenuates down to a soft floor (default -6 dB, NEVER hard zero
 * so Google SODA never triggers premature endpointing) and snaps back to 1.0x immediately on
 * the next syllable onset.
 */
class CausalDereverbFilter(
    private val minTailGain: Float = 0.50f // -6 dB soft floor (SODA-safe, zero hard-gate resets)
) {
    companion object {
        private const val SUBFRAME_SAMPLES = 480 // 10 ms @ 48 kHz
    }

    private var envFast: Float = 0f
    private var envLate: Float = 0f
    private var currentGain: Float = 1.0f

    fun reset() {
        envFast = 0f
        envLate = 0f
        currentGain = 1.0f
    }

    /** Processes 16-bit LE mono PCM @ 48 kHz with wet/dry [strength] in [0f, 1f]. */
    fun process(pcm16Le: ByteArray, strength: Float = 1.0f): ByteArray {
        val s = strength.coerceIn(0f, 1f)
        if (s <= 0.01f || pcm16Le.size < 2) return pcm16Le

        val totalSamples = pcm16Le.size / 2
        val out = ByteArray(pcm16Le.size)
        var offset = 0

        while (offset < totalSamples) {
            val len = (totalSamples - offset).coerceAtMost(SUBFRAME_SAMPLES)
            var sumSq = 0.0
            for (i in 0 until len) {
                val b = (offset + i) * 2
                val sample = ((pcm16Le[b + 1].toInt() shl 8) or (pcm16Le[b].toInt() and 0xFF)).toFloat() / 32768f
                sumSq += (sample * sample).toDouble()
            }
            val rms = sqrt(sumSq / len + 1e-12).toFloat()

            // Fast direct-speech envelope (~15ms release) vs slow ~220ms room-reverb envelope
            val fastAlpha = if (rms >= envFast) 0.75f else 0.50f
            envFast += fastAlpha * (rms - envFast)

            val lateAlpha = if (rms >= envLate) 0.14f else 0.04f
            envLate += lateAlpha * (rms - envLate)

            // Estimate direct-to-reverberant ratio (DRR):
            //   - When envFast >= envLate * 0.90 -> direct syllable onset/nucleus -> gain = 1.0
            //   - When envFast <  envLate * 0.90 -> decaying reverb tail -> soft attenuation toward minTailGain
            val targetGain = if (envLate < 1e-4f || envFast >= envLate * 0.90f) {
                1.0f
            } else {
                val ratio = (envFast / (envLate * 0.90f)).coerceIn(0f, 1f)
                val dryGain = minTailGain + (1.0f - minTailGain) * ratio
                1.0f - s * (1.0f - dryGain)
            }

            // Instant onset release (0.90) so Thai consonants are never clipped; crisp tail attenuation (0.55)
            val gainAlpha = if (targetGain > currentGain) 0.90f else 0.55f
            val startGain = currentGain
            currentGain += gainAlpha * (targetGain - currentGain)

            // Linearly interpolate gain across the 10 ms sub-frame (zero zipper/click artifacts)
            val invLen = 1.0f / len.coerceAtLeast(1)
            for (i in 0 until len) {
                val g = startGain + (currentGain - startGain) * (i * invLen)
                val b = (offset + i) * 2
                val raw = ((pcm16Le[b + 1].toInt() shl 8) or (pcm16Le[b].toInt() and 0xFF))
                val scaled = (raw * g).toInt().coerceIn(-32768, 32767)
                out[b] = (scaled and 0xFF).toByte()
                out[b + 1] = ((scaled shr 8) and 0xFF).toByte()
            }
            offset += len
        }
        return out
    }
}

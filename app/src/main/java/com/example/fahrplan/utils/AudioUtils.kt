package com.example.fahrplan.utils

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
            // Read 16-bit sample (little-endian)
            val low = pcm[i].toInt() and 0xFF
            val high = (pcm[i + 1].toInt() and 0xFF) shl 8
            val sample = (high or low).toShort().toFloat()

            // Apply gain
            val boosted = sample * gain

            // Clamp to 16-bit bounds to prevent clipping distortion
            val clamped = when {
                boosted > Short.MAX_VALUE -> Short.MAX_VALUE
                boosted < Short.MIN_VALUE -> Short.MIN_VALUE
                else -> boosted.toInt().toShort()
            }

            // Write back (little-endian)
            output[i] = (clamped.toInt() and 0xFF).toByte()
            output[i + 1] = ((clamped.toInt() ushr 8) and 0xFF).toByte()
        }
        return output
    }
}

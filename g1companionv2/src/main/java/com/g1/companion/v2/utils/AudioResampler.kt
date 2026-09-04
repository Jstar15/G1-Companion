package com.g1.companion.v2.utils

/**
 * Linear interpolation PCM resampler bridging sample rate differences (e.g., 16kHz <-> 48kHz).
 */
object AudioResampler {

    fun resample16BitMono(
        inputPcm: ByteArray,
        inputSampleRate: Int,
        outputSampleRate: Int
    ): ByteArray {
        if (inputSampleRate == outputSampleRate || inputPcm.isEmpty()) return inputPcm

        val inputSampleCount = inputPcm.size / 2
        val ratio = outputSampleRate.toDouble() / inputSampleRate.toDouble()
        val outputSampleCount = (inputSampleCount * ratio).toInt()
        val outputPcm = ByteArray(outputSampleCount * 2)

        for (i in 0 until outputSampleCount) {
            val srcIndex = i / ratio
            val index0 = srcIndex.toInt().coerceIn(0, inputSampleCount - 1)
            val index1 = (index0 + 1).coerceAtMost(inputSampleCount - 1)
            val fraction = srcIndex - index0

            val s0 = getShort(inputPcm, index0)
            val s1 = getShort(inputPcm, index1)
            val interpolated = (s0 + fraction * (s1 - s0)).toInt().coerceIn(-32768, 32767)

            putShort(outputPcm, i, interpolated.toShort())
        }

        return outputPcm
    }

    private fun getShort(data: ByteArray, index: Int): Short {
        val low = data[2 * index].toInt() and 0xFF
        val high = data[2 * index + 1].toInt()
        return ((high shl 8) or low).toShort()
    }

    private fun putShort(data: ByteArray, index: Int, value: Short) {
        data[2 * index] = (value.toInt() and 0xFF).toByte()
        data[2 * index + 1] = ((value.toInt() shr 8) and 0xFF).toByte()
    }
}

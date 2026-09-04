package com.g1.companion.v2.utils

/**
 * First-order Butterworth high-pass filter stripping low-frequency noise (80Hz rumble/wind).
 */
class HighPassFilter(
    cutoffHz: Float = 80f,
    sampleRateHz: Float = 48000f
) {
    private var alpha: Float = 0f
    private var prevInput = 0f
    private var prevOutput = 0f

    init {
        setCutoff(cutoffHz, sampleRateHz)
    }

    fun setCutoff(cutoffHz: Float, sampleRateHz: Float) {
        val dt = 1f / sampleRateHz
        val rc = 1f / (2f * Math.PI.toFloat() * cutoffHz)
        alpha = rc / (rc + dt)
    }

    fun processSample(input: Float): Float {
        val output = alpha * (prevOutput + input - prevInput)
        prevInput = input
        prevOutput = output
        return output
    }

    fun reset() {
        prevInput = 0f
        prevOutput = 0f
    }
}

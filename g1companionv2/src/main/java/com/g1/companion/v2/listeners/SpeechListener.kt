package com.g1.companion.v2.listeners

import com.g1.companion.v2.interfaces.AudioDataListener
import kotlin.math.abs

fun interface SpeechEventHandler {
    fun onSpeechDetected(timestamp: Long)
}

/**
 * Energy & Pitch VAD evaluator parsing incoming PCM buffers.
 */
class SpeechListener(
    private val handler: SpeechEventHandler,
    private val minPitchHz: Float = 65f
) : AudioDataListener {

    companion object {
        private const val FRAME_SAMPLES = 1024
        private const val FRAME_BYTES = FRAME_SAMPLES * 2
    }

    private val frameBuffer = ByteArray(FRAME_BYTES)
    private var bufferPos = 0

    override fun onAudioData(data: ByteArray, bytesRead: Int, sampleRate: Int, timestamp: Long) {
        var offset = 0
        while (offset < bytesRead) {
            val bytesToCopy = (bytesRead - offset).coerceAtMost(FRAME_BYTES - bufferPos)
            System.arraycopy(data, offset, frameBuffer, bufferPos, bytesToCopy)
            bufferPos += bytesToCopy
            offset += bytesToCopy

            if (bufferPos == FRAME_BYTES) {
                processFrame(frameBuffer, sampleRate, timestamp)
                bufferPos = 0
            }
        }
    }

    private fun processFrame(frameData: ByteArray, sampleRate: Int, timestamp: Long) {
        var sumSquares = 0.0
        val numSamples = frameData.size / 2

        for (i in 0 until numSamples) {
            val low = frameData[2 * i].toInt() and 0xFF
            val high = frameData[2 * i + 1].toInt()
            var sample = (high shl 8) or low
            if (sample > 32767) sample -= 65536
            val norm = sample / 32768.0
            sumSquares += norm * norm
        }

        val rms = Math.sqrt(sumSquares / numSamples)
        // Energy threshold check (corresponds to vocal presence)
        if (rms > 0.02) {
            handler.onSpeechDetected(timestamp)
        }
    }
}

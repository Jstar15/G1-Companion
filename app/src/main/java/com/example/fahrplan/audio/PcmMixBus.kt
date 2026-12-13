package com.example.fahrplan.audio

import kotlin.math.abs

/**
 * Mono mix bus for experimental multi-mic capture.
 *
 * The primary microphone's 48 kHz PCM drives the frame clock. The secondary stream (the G1 BLE mic)
 * is accumulated in a small ring and summed sample-for-sample. The result is one mono stream, which
 * is what every current ASR engine expects, so no downstream contract changes.
 *
 * Missing secondary audio is treated as silence, which makes the mixed mode degrade to the primary
 * microphone when the glasses are absent.
 */
class PcmMixBus(private val secondaryGain: Float = 0.8f) {
    private val buffer = ByteArray(48_000 * 2 * 2) // 2 s of 48 kHz PCM16
    private var readPos = 0
    private var writePos = 0
    private var size = 0

    @Synchronized
    fun reset() {
        readPos = 0
        writePos = 0
        size = 0
    }

    @Synchronized
    fun addSecondary(pcm: ByteArray) {
        var offset = 0
        while (offset < pcm.size) {
            val copy = minOf(pcm.size - offset, buffer.size - size)
            if (copy <= 0) {
                // Drop the oldest samples rather than letting the secondary stream lag forever.
                dropOldest(2)
                continue
            }
            for (i in 0 until copy) {
                buffer[writePos] = pcm[offset + i]
                writePos = (writePos + 1) % buffer.size
            }
            size += copy
            offset += copy
        }
    }

    @Synchronized
    fun mix(primary: ByteArray): ByteArray {
        if (primary.size < 2) return primary
        val output = ByteArray(primary.size)
        val wanted = primary.size
        val available = minOf(size, wanted)
        for (i in 0 until primary.size - 1 step 2) {
            val p = sample(primary, i)
            val s = if (i < available) {
                val lo = buffer[readPos].toInt() and 0xFF
                val hi = (buffer[(readPos + 1) % buffer.size].toInt() and 0xFF) shl 8
                readPos = (readPos + 2) % buffer.size
                size -= 2
                ((hi or lo).toShort().toInt() * secondaryGain).toInt()
            } else {
                0
            }
            val mixed = (p + s).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            output[i] = (mixed and 0xFF).toByte()
            output[i + 1] = ((mixed ushr 8) and 0xFF).toByte()
        }
        return output
    }

    private fun sample(pcm: ByteArray, i: Int): Int {
        val lo = pcm[i].toInt() and 0xFF
        val hi = (pcm[i + 1].toInt() and 0xFF) shl 8
        return (hi or lo).toShort().toInt()
    }

    private fun dropOldest(bytes: Int) {
        val drop = minOf(bytes.coerceAtLeast(2), size)
        readPos = (readPos + drop) % buffer.size
        size -= drop
    }
}

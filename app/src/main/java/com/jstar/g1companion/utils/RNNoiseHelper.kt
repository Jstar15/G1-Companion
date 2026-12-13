package com.jstar.g1companion.utils

import com.jstar.g1companion.cpp.Cpp
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RNNoiseHelper {

    // RNNoise strictly requires frames of 480 samples.
    // 480 samples * 2 bytes (16-bit PCM) = 960 bytes per chunk.
    private val frameSamples = 480
    private val frameBytes = frameSamples * 2

    // Buffer to hold incoming audio that might not align perfectly with 960 bytes
    private val buffer = ByteBuffer.allocate(frameBytes * 20).order(ByteOrder.LITTLE_ENDIAN)

    // Pointer to the C++ memory state
    private var rnnoiseState: Long = 0L

    // Reusable arrays to prevent garbage collection stuttering during recording
    private val chunkBytes = ByteArray(frameBytes)
    private val chunkFloats = FloatArray(frameSamples)

    /**
     * Rebuilds the native state. Synchronised because the native pointer is freed and recreated
     * here: a concurrent (or Main-dispatched) [process] used to be able to call into freed memory.
     */
    @Synchronized
    fun reset() {
        buffer.clear()
        release() // Clean up old state if we are restarting
        rnnoiseState = Cpp.createRNNoiseState()
    }

    @Synchronized
    fun process(pcmData: ByteArray): ByteArray {
        if (rnnoiseState == 0L) return pcmData // Failsafe if not initialized

        val outputStream = ByteArrayOutputStream(pcmData.size + frameBytes)
        var offset = 0
        // Feed the ring buffer in pieces small enough to fit. A single packet larger than the
        // 19,200-byte buffer used to throw BufferOverflowException.
        while (offset < pcmData.size) {
            val take = minOf(buffer.remaining(), pcmData.size - offset)
            buffer.put(pcmData, offset, take)
            offset += take
            drainFullFrames(outputStream)
        }
        return outputStream.toByteArray()
    }

    /** Processes every complete 960-byte frame currently buffered. */
    private fun drainFullFrames(outputStream: ByteArrayOutputStream) {
        if (buffer.position() < frameBytes) return
        buffer.flip()
        while (buffer.remaining() >= frameBytes) {
            // 1. Read exactly 960 bytes from the buffer
            buffer.get(chunkBytes)

            // 2. Convert 16-bit little-endian bytes to Floats
            // RNNoise expects floats scaled to typical PCM bounds (-32768 to 32767)
            var byteIndex = 0
            for (i in 0 until frameSamples) {
                val low = chunkBytes[byteIndex].toInt() and 0xFF
                val high = (chunkBytes[byteIndex + 1].toInt() and 0xFF) shl 8
                val sample = (high or low).toShort()
                chunkFloats[i] = sample.toFloat()
                byteIndex += 2
            }

            // 3. Process with RNNoise C++ library
            // (Your JNI code modifies the float array in-place)
            Cpp.rnNoise(rnnoiseState, chunkFloats)

            // 4. Convert cleaned Floats back to 16-bit bytes
            byteIndex = 0
            for (i in 0 until frameSamples) {
                val sampleFloat = chunkFloats[i]

                // Clamp values to Short bounds to prevent audio clipping distortion
                val sampleShort = when {
                    sampleFloat > Short.MAX_VALUE -> Short.MAX_VALUE
                    sampleFloat < Short.MIN_VALUE -> Short.MIN_VALUE
                    else -> sampleFloat.toInt().toShort()
                }

                chunkBytes[byteIndex] = (sampleShort.toInt() and 0xFF).toByte()
                chunkBytes[byteIndex + 1] = ((sampleShort.toInt() ushr 8) and 0xFF).toByte()
                byteIndex += 2
            }

            // 5. Write the cleaned chunk to the output stream
            outputStream.write(chunkBytes)
        }
        // Keep any leftover bytes (under 960) for the next incoming packet
        buffer.compact()
    }

    @Synchronized
    fun release() {
        if (rnnoiseState != 0L) {
            Cpp.destroyRNNoiseState(rnnoiseState)
            rnnoiseState = 0L
        }
    }
}

package com.g1.companion.v2.processors

import com.g1.companion.v2.buffers.AudioBuffer
import com.g1.companion.v2.dto.AudioPacket
import com.g1.companion.v2.interfaces.AudioDataListener
import java.util.Arrays

class AudioProcessor(
    private val targetFps: Int = 50
) : AudioDataListener {

    @Volatile private var running = false
    private var processingStartTime = -1L
    private var chunkIndex = 0

    private var chunkSize = 1920 // calculated based on sampleRate & targetFps
    private var audioChunkBuffer = ByteArray(chunkSize)
    private var currentBufferSize = 0

    fun start() {
        running = true
        processingStartTime = -1L
        chunkIndex = 0
    }

    fun stop() {
        running = false
    }

    override fun onAudioData(data: ByteArray, bytesRead: Int, sampleRate: Int, timestamp: Long) {
        if (!running || bytesRead <= 0) return

        val chunkDuration = 1.0 / targetFps
        val requiredBytes = (sampleRate * chunkDuration * 2).toInt()

        if (chunkSize != requiredBytes) {
            chunkSize = requiredBytes
            audioChunkBuffer = ByteArray(chunkSize)
            currentBufferSize = 0
        }

        if (processingStartTime == -1L) {
            processingStartTime = timestamp
            chunkIndex = 0
        }

        var offset = 0
        while (offset < bytesRead) {
            val remaining = chunkSize - currentBufferSize
            val copyLength = (bytesRead - offset).coerceAtMost(remaining)

            System.arraycopy(data, offset, audioChunkBuffer, currentBufferSize, copyLength)
            currentBufferSize += copyLength
            offset += copyLength

            if (currentBufferSize == chunkSize) {
                val packetTime = processingStartTime + (chunkIndex * (1000.0 / targetFps)).toLong()
                val chunkCopy = Arrays.copyOf(audioChunkBuffer, chunkSize)
                AudioBuffer.instance.addAudio(AudioPacket(chunkCopy, sampleRate, packetTime))
                chunkIndex++
                currentBufferSize = 0
            }
        }
    }
}

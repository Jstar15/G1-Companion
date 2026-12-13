package com.jstar.g1companion.utils

import android.util.Log
import com.konovalov.vad.webrtc.Vad
import com.konovalov.vad.webrtc.VadWebRTC
import com.konovalov.vad.webrtc.config.FrameSize
import com.konovalov.vad.webrtc.config.Mode
import com.konovalov.vad.webrtc.config.SampleRate
import java.util.ArrayDeque

class CloudSilenceSuppressor(
    vadSensitivity: String = "NORMAL",
    private val preRollFrames: Int = 30,  // 30 frames * 10ms = ~300ms pre-speech buffer
    private val postRollFrames: Int = 40  // 40 frames * 10ms = ~400ms post-speech hangover
) {
    @Volatile
    var isEnabled: Boolean = true

    /**
     * Set by [close]. Callers can (and do) keep pushing audio after teardown; touching the closed
     * WebRTC VAD from native code after `close()` is a use-after-free.
     */
    @Volatile
    private var isClosed = false

    private var vad: VadWebRTC = createVad(vadSensitivity)

    private val preRollQueue = ArrayDeque<ByteArray>(preRollFrames)
    private val frameBuffer = ByteArray(VAD_FRAME_BYTES)
    private var pcmBuffer = ByteArray(0)

    private var isHearingSpeech = false
    private var consecutiveSilenceFrames = 0

    var vadSensitivityMode: String = vadSensitivity
        set(value) {
            if (field != value) {
                field = value
                synchronized(this) {
                    if (isClosed) return
                    try {
                        vad.close()
                    } catch (e: Exception) {
                        Log.e(TAG, "Error closing previous VAD", e)
                    }
                    vad = createVad(value)
                }
            }
        }

    private fun createVad(sensitivity: String): VadWebRTC {
        return Vad.builder()
            .setSampleRate(SampleRate.SAMPLE_RATE_48K)
            .setFrameSize(FrameSize.FRAME_SIZE_480)
            .setMode(when (sensitivity) {
                "NORMAL" -> Mode.NORMAL
                "LOW_BITRATE" -> Mode.LOW_BITRATE
                "VERY_AGGRESSIVE" -> Mode.VERY_AGGRESSIVE
                else -> Mode.NORMAL
            })
            .build()
    }

    @Synchronized
    fun processAudio(pcm: ByteArray, onAudioPassThrough: (ByteArray) -> Unit) {
        if (isClosed) {
            // The VAD is gone; pass audio straight through rather than calling into freed memory.
            if (pcm.isNotEmpty()) onAudioPassThrough(pcm)
            return
        }
        if (!isEnabled) {
            if (pcmBuffer.isNotEmpty()) pcmBuffer = ByteArray(0)
            if (isHearingSpeech || preRollQueue.isNotEmpty()) resetState()
            if (pcm.isNotEmpty()) onAudioPassThrough(pcm)
            return
        }

        if (pcm.isEmpty()) return

        var inputOffset = 0

        // Handle accumulated remainder bytes from previous call
        if (pcmBuffer.isNotEmpty()) {
            val bytesNeeded = VAD_FRAME_BYTES - pcmBuffer.size
            if (pcm.size < bytesNeeded) {
                val pending = ByteArray(pcmBuffer.size + pcm.size)
                System.arraycopy(pcmBuffer, 0, pending, 0, pcmBuffer.size)
                System.arraycopy(pcm, 0, pending, pcmBuffer.size, pcm.size)
                pcmBuffer = pending
                return
            }

            System.arraycopy(pcmBuffer, 0, frameBuffer, 0, pcmBuffer.size)
            System.arraycopy(pcm, 0, frameBuffer, pcmBuffer.size, bytesNeeded)
            pcmBuffer = ByteArray(0)
            inputOffset = bytesNeeded
            processFrame(frameBuffer, onAudioPassThrough)
        }

        // Process full 10ms frames (960 bytes @ 48kHz 16-bit mono)
        while (pcm.size - inputOffset >= VAD_FRAME_BYTES) {
            System.arraycopy(pcm, inputOffset, frameBuffer, 0, VAD_FRAME_BYTES)
            inputOffset += VAD_FRAME_BYTES
            processFrame(frameBuffer, onAudioPassThrough)
        }

        // Keep trailing remainder
        pcmBuffer = if (inputOffset < pcm.size) {
            pcm.copyOfRange(inputOffset, pcm.size)
        } else {
            ByteArray(0)
        }
    }

    private fun processFrame(frame: ByteArray, onAudioPassThrough: (ByteArray) -> Unit) {
        val isSpeech = try {
            vad.isSpeech(frame)
        } catch (e: Exception) {
            Log.e(TAG, "VAD speech check error", e)
            false
        }

        if (isSpeech) {
            consecutiveSilenceFrames = 0

            if (!isHearingSpeech) {
                isHearingSpeech = true
                // Flush all pre-roll frames so speech start is not clipped
                while (!preRollQueue.isEmpty()) {
                    val preRollChunk = preRollQueue.poll()
                    if (preRollChunk != null) {
                        onAudioPassThrough(preRollChunk)
                    }
                }
            }

            onAudioPassThrough(frame.copyOf())
        } else {
            if (!isHearingSpeech) {
                // In silence before speech: buffer into pre-roll queue
                if (preRollQueue.size >= preRollFrames) {
                    preRollQueue.poll()
                }
                preRollQueue.offer(frame.copyOf())
            } else {
                // Post-roll hangover period
                consecutiveSilenceFrames++
                onAudioPassThrough(frame.copyOf())

                if (consecutiveSilenceFrames >= postRollFrames) {
                    isHearingSpeech = false
                    consecutiveSilenceFrames = 0
                    preRollQueue.clear()
                }
            }
        }
    }

    @Synchronized
    fun reset() {
        resetState()
    }

    private fun resetState() {
        pcmBuffer = ByteArray(0)
        preRollQueue.clear()
        isHearingSpeech = false
        consecutiveSilenceFrames = 0
    }

    @Synchronized
    fun close() {
        if (isClosed) return
        isClosed = true
        resetState()
        try {
            vad.close()
        } catch (e: Exception) {
            Log.e(TAG, "Error closing CloudSilenceSuppressor VAD", e)
        }
    }

    companion object {
        private const val TAG = "CloudSilenceSuppressor"
        private const val VAD_FRAME_SAMPLES = 480
        private const val VAD_FRAME_BYTES = VAD_FRAME_SAMPLES * 2 // 960 bytes for 10ms at 48kHz PCM
    }
}

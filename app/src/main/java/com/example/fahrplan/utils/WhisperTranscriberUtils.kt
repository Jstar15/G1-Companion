package com.example.fahrplan.utils

import android.util.Log
import com.example.fahrplan.translator.AudioConverter
import com.konovalov.vad.webrtc.Vad
import com.konovalov.vad.webrtc.config.FrameSize
import com.konovalov.vad.webrtc.config.Mode
import com.konovalov.vad.webrtc.config.SampleRate

internal class LocalVoiceSegmenter(
    vadSensitivity: String = "AGGRESSIVE"
) {
    private val vad = Vad.builder()
        .setSampleRate(SampleRate.SAMPLE_RATE_48K)
        .setFrameSize(FrameSize.FRAME_SIZE_480)
        .setMode(when(vadSensitivity) {
            "NORMAL" -> Mode.NORMAL
            "LOW_BITRATE" -> Mode.LOW_BITRATE
            "VERY_AGGRESSIVE" -> Mode.VERY_AGGRESSIVE
            else -> Mode.AGGRESSIVE
        })
        .build()

    private val localAudioBuffer = FloatAccumulator(16_000)
    private val rollingPrefixBuffer = RollingFloatBuffer(PREFIX_SIZE)
    private val vadFrameBuffer = ByteArray(VAD_FRAME_BYTES)
    private val vadFloatFrameBuffer = FloatArray(VAD_FRAME_SAMPLES)

    private var vadPcmBuffer = ByteArray(0)
    private var consecutiveSilenceFrames = 0
    private var currentSpeechSamples = 0
    private var isHearingVoice = false

    fun appendAudio(pcm: ByteArray, onSegmentReady: (FloatArray) -> Unit) {
        var inputOffset = 0

        if (vadPcmBuffer.isNotEmpty()) {
            val bytesNeeded = VAD_FRAME_BYTES - vadPcmBuffer.size
            if (pcm.size < bytesNeeded) {
                val pending = ByteArray(vadPcmBuffer.size + pcm.size)
                System.arraycopy(vadPcmBuffer, 0, pending, 0, vadPcmBuffer.size)
                System.arraycopy(pcm, 0, pending, vadPcmBuffer.size, pcm.size)
                vadPcmBuffer = pending
                return
            }

            System.arraycopy(vadPcmBuffer, 0, vadFrameBuffer, 0, vadPcmBuffer.size)
            System.arraycopy(pcm, 0, vadFrameBuffer, vadPcmBuffer.size, bytesNeeded)
            vadPcmBuffer = ByteArray(0)
            inputOffset = bytesNeeded
            processVadFrame(vadFrameBuffer, onSegmentReady)
        }

        while (pcm.size - inputOffset >= VAD_FRAME_BYTES) {
            System.arraycopy(pcm, inputOffset, vadFrameBuffer, 0, VAD_FRAME_BYTES)
            inputOffset += VAD_FRAME_BYTES
            processVadFrame(vadFrameBuffer, onSegmentReady)
        }

        vadPcmBuffer = if (inputOffset < pcm.size) {
            pcm.copyOfRange(inputOffset, pcm.size)
        } else {
            ByteArray(0)
        }
    }

    fun flush(onSegmentReady: (FloatArray) -> Unit) {
        if (vadPcmBuffer.isNotEmpty()) {
            val floats = AudioConverter.pcmToFloat(vadPcmBuffer)
            if (floats.isNotEmpty()) {
                localAudioBuffer.append(AudioConverter.resample48To16(floats))
            }
            vadPcmBuffer = ByteArray(0)
        }

        if (localAudioBuffer.isNotEmpty()) {
            triggerSegment(onSegmentReady)
        }
    }

    fun reset() {
        vadPcmBuffer = ByteArray(0)
        localAudioBuffer.clear()
        rollingPrefixBuffer.clear()
        consecutiveSilenceFrames = 0
        currentSpeechSamples = 0
        isHearingVoice = false
    }

    fun close() {
        reset()
        try {
            vad.close()
        } catch (e: Exception) {
            Log.e(TAG, "Error closing VAD", e)
        }
    }

    private fun processVadFrame(frame: ByteArray, onSegmentReady: (FloatArray) -> Unit) {
        AudioConverter.pcmToFloat(frame, vadFloatFrameBuffer, 0)

        val isSpeech = try {
            vad.isSpeech(frame)
        } catch (e: Exception) {
            Log.e(TAG, "VAD error", e)
            false
        }

        val resampledFrame = AudioConverter.resample48To16(vadFloatFrameBuffer)

        if (!isSpeech) {
            if (!isHearingVoice) {
                rollingPrefixBuffer.append(resampledFrame)
            }

            if (isHearingVoice) {
                consecutiveSilenceFrames++
                localAudioBuffer.append(resampledFrame)

                val shouldTrigger =
                    (consecutiveSilenceFrames >= REQUIRED_SILENCE_FRAMES_FOR_TRIGGER &&
                            localAudioBuffer.size >= MIN_LOCAL_AUDIO_SAMPLES) ||
                            localAudioBuffer.size >= MAX_BUFFER_SIZE

                if (shouldTrigger) triggerSegment(onSegmentReady)
            }
        } else {
            consecutiveSilenceFrames = 0

            if (!isHearingVoice) {
                isHearingVoice = true
                currentSpeechSamples = 0
                localAudioBuffer.clear()
                localAudioBuffer.append(rollingPrefixBuffer)
            }

            currentSpeechSamples += resampledFrame.size
            localAudioBuffer.append(resampledFrame)

            if (localAudioBuffer.size >= MAX_BUFFER_SIZE) {
                triggerSegment(onSegmentReady)
            }
        }
    }

    private fun triggerSegment(onSegmentReady: (FloatArray) -> Unit) {
        if (localAudioBuffer.isEmpty()) return

        if (currentSpeechSamples < MIN_LOCAL_SPEECH_SAMPLES) {
            resetCurrentSegment()
            return
        }

        val data = localAudioBuffer.toFloatArray()
        resetCurrentSegment()
        onSegmentReady(data)
    }

    private fun resetCurrentSegment() {
        localAudioBuffer.clear()
        isHearingVoice = false
        consecutiveSilenceFrames = 0
        currentSpeechSamples = 0
    }

    companion object {
        private const val TAG = "LocalVoiceSegmenter"
        const val SAMPLE_RATE = 48_000
        private const val VAD_FRAME_SAMPLES = 480
        private const val VAD_FRAME_BYTES = VAD_FRAME_SAMPLES * 2
        private const val PREFIX_SIZE = 16_000 // 1 second rolling prefix (16kHz)
        private const val MAX_BUFFER_SIZE = 16_000 * 10 // 10 seconds max (16kHz)
        private const val MIN_LOCAL_AUDIO_SAMPLES = 16_000 / 10 // ~100ms
        private const val MIN_LOCAL_SPEECH_SAMPLES = 16_000 / 4 // ~250ms of VAD-confirmed speech
        private const val REQUIRED_SILENCE_FRAMES_FOR_TRIGGER = 6 // ~60ms at 10ms frames
    }
}

internal object WhisperTranscriptFilter {
    fun isUseful(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false

        // 1. Filter out text entirely in brackets or parentheses (hallucinations/annotations)
        if ((trimmed.startsWith("[") && trimmed.endsWith("]")) ||
            (trimmed.startsWith("(") && trimmed.endsWith(")"))) {
            return false
        }

        // 2. Filter out heavy repetitions like "oh oh oh oh"
        val words = trimmed.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size >= 3) {
            val firstWord = words[0]
            if (words.all { it == firstWord }) {
                return false
            }
        }

        val normalized = trimmed
            .lowercase()
            .replace("_", " ")
            .replace("[", "")
            .replace("]", "")
            .replace("(", "")
            .replace(")", "")
            .trim()

        val rubbishSet = setOf(
            "blank audio",
            "no speech",
            "nospeech",
            "silence",
            "silent",
            "audio blank",
            "blank",
            "music",
            "♪",
            "inaudible",
            "background noise",
            "laughter",
            "noise",
            "thank you for watching", // Common hallucination
            "you"
        )

        return normalized !in rubbishSet
    }

    fun trimToMaxLength(text: String, maxLength: Int): String =
        if (text.length > maxLength) text.takeLast(maxLength) else text
}

private class FloatAccumulator(initialCapacity: Int) {
    private var data = FloatArray(initialCapacity)
    var size: Int = 0
        private set

    fun append(source: FloatArray) {
        append(source, source.size)
    }

    fun append(source: FloatArray, count: Int) {
        if (count <= 0) return
        ensureCapacity(size + count)
        System.arraycopy(source, 0, data, size, count)
        size += count
    }

    fun append(source: RollingFloatBuffer) {
        append(source.toFloatArray())
    }

    fun clear() {
        size = 0
    }

    fun isEmpty(): Boolean = size == 0

    fun isNotEmpty(): Boolean = size > 0

    fun toFloatArray(): FloatArray = data.copyOf(size)

    private fun ensureCapacity(requiredSize: Int) {
        if (requiredSize <= data.size) return
        var newCapacity = data.size.coerceAtLeast(1)
        while (newCapacity < requiredSize) newCapacity *= 2
        data = data.copyOf(newCapacity)
    }
}

private class RollingFloatBuffer(private val capacity: Int) {
    private val data = FloatArray(capacity)
    private var writeIndex = 0
    private var count = 0

    fun append(source: FloatArray) {
        append(source, source.size)
    }

    fun append(source: FloatArray, sourceCount: Int) {
        if (sourceCount <= 0 || capacity <= 0) return

        if (sourceCount >= capacity) {
            System.arraycopy(source, sourceCount - capacity, data, 0, capacity)
            writeIndex = 0
            count = capacity
            return
        }

        var sourceOffset = 0
        var remaining = sourceCount
        while (remaining > 0) {
            val chunk = minOf(remaining, capacity - writeIndex)
            System.arraycopy(source, sourceOffset, data, writeIndex, chunk)
            writeIndex = (writeIndex + chunk) % capacity
            sourceOffset += chunk
            remaining -= chunk
        }
        count = (count + sourceCount).coerceAtMost(capacity)
    }

    fun clear() {
        writeIndex = 0
        count = 0
    }

    fun toFloatArray(): FloatArray {
        val output = FloatArray(count)
        if (count == 0) return output

        val start = (writeIndex - count + capacity) % capacity
        val firstChunk = minOf(count, capacity - start)
        System.arraycopy(data, start, output, 0, firstChunk)

        val remaining = count - firstChunk
        if (remaining > 0) {
            System.arraycopy(data, 0, output, firstChunk, remaining)
        }
        return output
    }
}

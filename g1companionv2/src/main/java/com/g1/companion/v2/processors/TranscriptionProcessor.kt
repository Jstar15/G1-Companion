package com.g1.companion.v2.processors

import android.util.Log
import com.g1.companion.v2.dto.Speech
import com.g1.companion.v2.interfaces.AudioDataListener
import com.g1.companion.v2.interfaces.TranscriberService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.util.Arrays

class TranscriptionProcessor(
    private var transcriberService: TranscriberService,
    private val subtitleProcessor: SubtitleProcessor,
    private var sampleRate: Int = 48000,
    private val preBufferDelayMs: Long = 250L,
    private val postBufferDelayMs: Long = 100L
) : AudioDataListener {

    private val scope = CoroutineScope(Dispatchers.IO)

    private val preBuffer = ByteArrayOutputStream()
    private val recordingSegments = mutableListOf<RecordingSegment>()
    @Volatile private var currentSegment: RecordingSegment? = null

    private var preBufferMaxSize = (sampleRate * 2 * (preBufferDelayMs / 1000.0)).toInt()

    private class RecordingSegment(val startTime: Long) {
        val buffer = ByteArrayOutputStream()
        var stopTime: Long = 0L
        @Volatile var finished: Boolean = false
    }

    fun setTranscriberService(service: TranscriberService) {
        this.transcriberService = service
    }

    fun isRecording(): Boolean = currentSegment != null

    fun startRecording() {
        val startTime = System.currentTimeMillis()
        val segment = RecordingSegment(startTime)
        runCatching {
            segment.buffer.write(preBuffer.toByteArray())
        }
        preBuffer.reset()
        currentSegment = segment

        synchronized(recordingSegments) {
            recordingSegments.add(segment)
        }
    }

    fun stopRecording() {
        val segmentToStop = currentSegment ?: return
        currentSegment = null

        scope.launch {
            try {
                kotlinx.coroutines.delay(postBufferDelayMs)
            } catch (e: Exception) {
                // Ignore interruption
            }
            segmentToStop.finished = true
            segmentToStop.stopTime = System.currentTimeMillis()

            synchronized(recordingSegments) {
                recordingSegments.remove(segmentToStop)
            }

            processAudioSegment(segmentToStop)
        }
    }

    override fun onAudioData(data: ByteArray, bytesRead: Int, sampleRate: Int, timestamp: Long) {
        if (bytesRead <= 0) return
        this.sampleRate = sampleRate
        preBufferMaxSize = (sampleRate * 2 * (preBufferDelayMs / 1000.0)).toInt().coerceAtLeast(1024)

        preBuffer.write(data, 0, bytesRead)
        if (preBuffer.size() > preBufferMaxSize) {
            val excess = preBuffer.size() - preBufferMaxSize
            val trimmed = Arrays.copyOfRange(preBuffer.toByteArray(), excess, preBuffer.size())
            preBuffer.reset()
            preBuffer.write(trimmed)
        }

        synchronized(recordingSegments) {
            for (segment in recordingSegments) {
                if (!segment.finished) {
                    runCatching {
                        segment.buffer.write(data, 0, bytesRead)
                    }
                }
            }
        }
    }

    private fun processAudioSegment(segment: RecordingSegment) {
        val pcmBytes = segment.buffer.toByteArray()
        if (pcmBytes.isEmpty()) return

        scope.launch {
            val result = transcriberService.transcribe(pcmBytes, sampleRate, "en")
            result.onSuccess { speech ->
                if (speech.text.isNotBlank()) {
                    subtitleProcessor.processSpeech(speech)
                }
            }.onFailure { error ->
                Log.e("TranscriptionProcessor", "Transcription error", error)
            }
        }
    }
}

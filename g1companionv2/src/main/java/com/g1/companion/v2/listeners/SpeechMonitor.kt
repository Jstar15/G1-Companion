package com.g1.companion.v2.listeners

import com.g1.companion.v2.processors.TranscriptionProcessor
import com.g1.companion.v2.shared.SharedAudioCapture

class SpeechMonitor(
    private val sharedCapture: SharedAudioCapture,
    private val transcriptionProcessor: TranscriptionProcessor,
    private val silenceThresholdMs: Long = 300L,
    private val requiredSpeechDurationMs: Long = 200L,
    private val maxRecordingDurationMs: Long = 4000L
) {

    @Volatile private var firstSpeechTime = 0L
    @Volatile private var lastSpeechTime = 0L
    @Volatile private var recordingStartTime = 0L

    private val speechListener = SpeechListener({ timestamp ->
        lastSpeechTime = timestamp
        if (!transcriptionProcessor.isRecording()) {
            if (firstSpeechTime == 0L) {
                firstSpeechTime = timestamp
            } else if (timestamp - firstSpeechTime >= requiredSpeechDurationMs) {
                transcriptionProcessor.startRecording()
                recordingStartTime = timestamp
            }
        }
    })

    private var monitorThread: Thread? = null

    init {
        sharedCapture.addListener(speechListener)
        sharedCapture.addListener(transcriptionProcessor)
    }

    fun startMonitoring() {
        monitorThread?.interrupt()
        monitorThread = Thread({
            while (!Thread.currentThread().isInterrupted) {
                val now = System.currentTimeMillis()

                if (transcriptionProcessor.isRecording()) {
                    val silenceDuration = now - lastSpeechTime
                    val recordingDuration = now - recordingStartTime
                    if (silenceDuration >= silenceThresholdMs || recordingDuration >= maxRecordingDurationMs) {
                        transcriptionProcessor.stopRecording()
                        firstSpeechTime = 0L
                    }
                } else {
                    if (now - lastSpeechTime > silenceThresholdMs) {
                        firstSpeechTime = 0L
                    }
                }

                try {
                    Thread.sleep(40)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }, "SpeechMonitor-Thread").also { it.start() }
    }

    fun stopMonitoring() {
        monitorThread?.interrupt()
        monitorThread = null
    }
}

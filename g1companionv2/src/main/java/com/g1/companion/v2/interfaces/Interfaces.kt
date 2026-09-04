package com.g1.companion.v2.interfaces

import com.g1.companion.v2.dto.Speech
import com.g1.companion.v2.dto.Subtitle

/**
 * Listener functional interface for receiving raw PCM audio stream blocks.
 */
fun interface AudioDataListener {
    fun onAudioData(data: ByteArray, bytesRead: Int, sampleRate: Int, timestamp: Long)
}

/**
 * Interface for audio input capturers (Phone Mic, G1 Glasses Mic).
 */
interface AudioCapturePipeline {
    fun start()
    fun stop()
    fun addListener(listener: AudioDataListener)
    fun removeListener(listener: AudioDataListener)
    fun isCapturing(): Boolean
}

/**
 * Interface for Voice Activity Detection algorithm implementations.
 */
interface VoiceActivityDetector {
    fun processFrame(pcmData: ByteArray, sampleRate: Int): Boolean
}

/**
 * Interface for Speech-to-Text transcription engines.
 */
interface TranscriberService {
    suspend fun transcribe(
        pcmBytes: ByteArray,
        sampleRate: Int,
        languageCode: String
    ): Result<Speech>
}

/**
 * Interface for Text Translation engines.
 */
interface TranslatorService {
    suspend fun translate(
        text: String,
        sourceLang: String,
        targetLang: String,
        contextHistory: List<String>
    ): Result<String>
}

/**
 * Interface for Smart Glasses HUD display output.
 */
interface GlassesRenderer {
    suspend fun renderSubtitle(subtitle: Subtitle)
    suspend fun clear()
}

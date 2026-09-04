package com.g1.companion.v2.dto

import java.util.UUID

/**
 * AudioPacket holds raw PCM chunk data with its sample rate and emission timestamp.
 */
data class AudioPacket(
    val pcmData: ByteArray,
    val sampleRate: Int = 48000,
    val timestamp: Long = System.currentTimeMillis()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AudioPacket) return false
        return pcmData.contentEquals(other.pcmData) &&
                sampleRate == other.sampleRate &&
                timestamp == other.timestamp
    }

    override fun hashCode(): Int {
        var result = pcmData.contentHashCode()
        result = 31 * result + sampleRate
        result = 31 * result + timestamp.hashCode()
        return result
    }
}

/**
 * Speech represents a single transcribed voice segment before translation.
 */
data class Speech(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    val startTime: Long = timestamp,
    val endTime: Long = timestamp + 1000L
) {
    val durationMs: Long get() = (endTime - startTime).coerceAtLeast(100L)
}

/**
 * Subtitle represents a finalized original + translated text block ready for display.
 */
data class Subtitle(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val durationMs: Long = 2000L,
    val displayDelayMs: Int = 0,
    val originalText: String,
    val translatedText: String,
    val sourceLang: String = "English",
    val targetLang: String = "Thai"
) {
    val adjustedTimestamp: Long get() = (timestamp - displayDelayMs).coerceAtLeast(0L)
}

/**
 * Frame represents an encoded JPEG image or video frame.
 */
data class Frame(
    val imageBytes: ByteArray,
    val timestamp: Long = System.currentTimeMillis()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Frame) return false
        return imageBytes.contentEquals(other.imageBytes) && timestamp == other.timestamp
    }

    override fun hashCode(): Int {
        var result = imageBytes.contentHashCode()
        result = 31 * result + timestamp.hashCode()
        return result
    }
}

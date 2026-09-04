package com.g1.companion.v2.config

import com.g1.companion.v2.enums.AudioSourceType
import com.g1.companion.v2.enums.GlassesDisplayMode
import com.g1.companion.v2.enums.Language
import com.g1.companion.v2.enums.TranscriptionModel
import com.g1.companion.v2.enums.TranslationModel

/**
 * Single-source-of-truth configuration class holding all tunable parameters
 * for audio capture, VAD, transcription, translation, and G1 glasses HUD display.
 */
data class AppConfiguration(
    // --- Audio Settings ---
    val sampleRate: Int = 48000,
    val sampleSizeInBits: Int = 16,
    val sampleChannel: Int = 1,
    val audioSource: AudioSourceType = AudioSourceType.PHONE_MIC,
    val phoneMicGain: Float = 1.0f,
    val glassesMicGain: Float = 1.0f,

    // --- Voice Activity Detection (VAD) Settings ---
    val minPitchHz: Float = 65f,
    val requiredSpeechDurationMs: Long = 200L,
    val silenceThresholdMs: Long = 300L,
    val maxRecordingDurationMs: Long = 4000L,
    val preBufferDelayMs: Long = 250L,
    val postBufferDelayMs: Long = 100L,

    // --- Transcription Engine Settings ---
    val transcriptionService: TranscriptionModel = TranscriptionModel.CLOUD_WHISPER,
    val sourceLanguage: Language = Language.ENGLISH,
    val openAiApiKey: String = "",

    // --- Translation Engine Settings ---
    val translationEnabled: Boolean = true,
    val translationService: TranslationModel = TranslationModel.GPT_4O_MINI,
    val targetLanguage: Language = Language.THAI,
    val mergeGapMs: Long = 500L,
    val contextLifetimeMs: Long = 10000L,

    // --- Accessibility & Playback Settings ---
    val ttsEnabled: Boolean = false,
    val ttsSpeed: Float = 1.0f,

    // --- G1 Glasses Display Settings ---
    val glassesEnabled: Boolean = true,
    val displayMode: GlassesDisplayMode = GlassesDisplayMode.NATIVE_TEXT,
    val displayDelayMs: Int = 200,
    val maxLinesPerPage: Int = 3
) {
    val activeAudioGain: Float
        get() = if (audioSource == AudioSourceType.G1_GLASSES_MIC) glassesMicGain else phoneMicGain

    val transcribeSourceLanguageCode: String
        get() = sourceLanguage.bcp47

    val translateSourceLanguageCode: String
        get() = sourceLanguage.iso639

    val translateDestinationLanguageCode: String
        get() = targetLanguage.iso639
}

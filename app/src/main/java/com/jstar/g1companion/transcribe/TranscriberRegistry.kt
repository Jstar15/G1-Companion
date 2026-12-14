package com.jstar.g1companion.transcribe

import com.jstar.g1companion.download.ZipformerModelSpec
import com.jstar.g1companion.viewmodel.SettingsViewModel
import kotlinx.coroutines.CoroutineScope

/**
 * Owns the ASR engines shared by Live Translation, Live Transcription and the AI assistant.
 *
 * Both ViewModels used to build their own copy of this set and then release only the cloud and
 * native engines in `onCleared()`. The Zipformer/Parakeet engines — each holding a ~150-650 MB
 * recognizer — were never released, so every visit to the Translate or Transcribe screen leaked a
 * model. Everything that has to happen to all of them (clear, release, resolve) lives here now.
 */
class TranscriberRegistry(
    private val scope: CoroutineScope,
    application: android.app.Application,
    initialApiKey: String
) {
    val cloudWhisper = CloudWhisperTranscriber(scope, initialApiKey)
    val nativeSpeech = NativeSpeechTranscriber(scope, application)
    val zipformerThai = SherpaZipformerThaiTranscriber(scope, application, ZipformerModelSpec.THAI)
    val zipformerEnglish = SherpaZipformerThaiTranscriber(scope, application, ZipformerModelSpec.ENGLISH)
    val zipformerSpanish = SherpaZipformerThaiTranscriber(scope, application, ZipformerModelSpec.SPANISH)

    /** Every engine, in a stable order. */
    fun all(): List<TranscriberEngine> = listOf(
        cloudWhisper,
        nativeSpeech,
        zipformerThai,
        zipformerEnglish,
        zipformerSpanish
    )

    /** Same model-string mapping both ViewModels had inline. */
    fun resolveTranscriber(model: String): TranscriberEngine = when {
        model == SettingsViewModel.MODEL_OFFLINE_THAI_ZIPFORMER -> zipformerThai
        model == SettingsViewModel.MODEL_OFFLINE_ENGLISH -> zipformerEnglish
        model == SettingsViewModel.MODEL_OFFLINE_SPANISH -> zipformerSpanish
        model.startsWith("Native", ignoreCase = true) -> nativeSpeech
        else -> cloudWhisper
    }

    /** Clears live transcripts on every engine. */
    fun clearAllLive() {
        all().forEach { runCatching { it.clearLive() } }
    }

    /** Releases every engine's native resources. */
    fun releaseAll() {
        all().forEach { runCatching { it.release() } }
    }
}

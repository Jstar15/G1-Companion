package com.g1.companion.v2.processors

import android.util.Log
import com.g1.companion.v2.buffers.SpeechBuffer
import com.g1.companion.v2.buffers.SubtitleBuffer
import com.g1.companion.v2.dto.Speech
import com.g1.companion.v2.dto.Subtitle
import com.g1.companion.v2.interfaces.GlassesRenderer
import com.g1.companion.v2.interfaces.TranslatorService
import com.g1.companion.v2.utils.TtsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SubtitleProcessor(
    private var translatorService: TranslatorService,
    private var glassesRenderer: GlassesRenderer? = null,
    private var ttsManager: TtsManager? = null,
    private var sourceLangIso: String = "en",
    private var targetLangIso: String = "th",
    private var translationEnabled: Boolean = true,
    private var mergeGapMs: Long = 500L
) {

    private val scope = CoroutineScope(Dispatchers.IO)
    private val speechBuffer = SpeechBuffer.instance
    private val subtitleBuffer = SubtitleBuffer.instance

    fun setTranslatorService(service: TranslatorService) {
        this.translatorService = service
    }

    fun setGlassesRenderer(renderer: GlassesRenderer?) {
        this.glassesRenderer = renderer
    }

    fun setTtsManager(tts: TtsManager?) {
        this.ttsManager = tts
    }

    fun updateLanguages(sourceIso: String, targetIso: String, enabled: Boolean) {
        this.sourceLangIso = sourceIso
        this.targetLangIso = targetIso
        this.translationEnabled = enabled
    }

    fun processSpeech(speech: Speech) {
        if (speech.text.isBlank()) return
        speechBuffer.addSpeech(speech)
        scope.launch {
            processPendingSpeeches()
        }
    }

    private suspend fun processPendingSpeeches() {
        val speech = speechBuffer.pollSpeech() ?: return

        var translatedText = speech.text
        if (translationEnabled && sourceLangIso != targetLangIso) {
            val contextHistory = subtitleBuffer.getLastSubtitles(5).map { "${it.originalText} -> ${it.translatedText}" }
            val result = translatorService.translate(speech.text, sourceLangIso, targetLangIso, contextHistory)
            result.onSuccess { text ->
                if (text.isNotBlank()) translatedText = text
            }.onFailure { err ->
                Log.e("SubtitleProcessor", "Translation error", err)
            }
        }

        val subtitle = Subtitle(
            timestamp = speech.timestamp,
            durationMs = speech.durationMs,
            originalText = speech.text,
            translatedText = translatedText,
            sourceLang = sourceLangIso,
            targetLang = targetLangIso
        )

        subtitleBuffer.addSubtitle(subtitle)

        glassesRenderer?.renderSubtitle(subtitle)

        if (ttsManager != null) {
            ttsManager?.speak(translatedText, targetLangIso)
        }
    }
}

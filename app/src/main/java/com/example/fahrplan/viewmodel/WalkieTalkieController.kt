package com.example.fahrplan.viewmodel

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.fahrplan.controller.MicLoopbackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Two-sided conversation translator built on the proven live-translate pipeline.
 *
 * Walkie-talkie semantics: each side has its own microphone and language, one side is listened to
 * at a time (the audio stack owns a single capture session), and every finished phrase is appended
 * to a left/right chat log. Glasses receive the translated stream of whichever side is talking.
 */
class WalkieTalkieController(
    context: Context,
    private val settings: SettingsViewModel,
    private val live: LiveTranslationViewModel,
    private val scope: CoroutineScope
) {
    data class Side(
        val id: Int,
        val name: String,
        val languageCode: String,
        val mic: MicLoopbackController.AudioSource
    )

    data class Message(
        val id: Long,
        val side: Int,
        val original: String,
        val translated: String,
        val languageCode: String
    )

    private val prefs = context.getSharedPreferences("walkie_settings", Context.MODE_PRIVATE)

    var sideA by mutableStateOf(loadSide(0, "en", MicLoopbackController.AudioSource.PHONE))
        private set
    var sideB by mutableStateOf(loadSide(1, "th", MicLoopbackController.AudioSource.GLASSES))
        private set

    val sides: List<Side> get() = listOf(sideA, sideB)

    var messages by mutableStateOf<List<Message>>(emptyList())
        private set

    var activeSideId by mutableStateOf<Int?>(null)
        private set

    var status by mutableStateOf("Hold a side to talk")
        private set

    var partialTranscript by mutableStateOf("")
        private set

    private var collectJob: Job? = null
    private var partialJob: Job? = null
    private var savedSource: String? = null
    private var savedTarget: String? = null
    private var savedMic: MicLoopbackController.AudioSource? = null
    private var savedStream = true
    private val seenIds = mutableSetOf<Long>()

    private fun loadSide(id: Int, defaultLang: String, defaultMic: MicLoopbackController.AudioSource): Side {
        val name = if (id == 0) "Person A" else "Person B"
        val lang = prefs.getString("side_${id}_lang", defaultLang) ?: defaultLang
        val micName = prefs.getString("side_${id}_mic", defaultMic.name) ?: defaultMic.name
        val mic = MicLoopbackController.AudioSource.entries
            .firstOrNull { it.name == micName } ?: defaultMic
        return Side(id, name, lang, mic)
    }

    fun setLanguage(id: Int, code: String) {
        if (id == 0) sideA = sideA.copy(languageCode = code) else sideB = sideB.copy(languageCode = code)
        prefs.edit().putString("side_${id}_lang", code).apply()
    }

    fun setMic(id: Int, source: MicLoopbackController.AudioSource) {
        if (id == 0) sideA = sideA.copy(mic = source) else sideB = sideB.copy(mic = source)
        prefs.edit().putString("side_${id}_mic", source.name).apply()
    }

    fun swapLanguages() {
        val a = sideA.languageCode
        setLanguage(0, sideB.languageCode)
        setLanguage(1, a)
    }

    fun start(id: Int) {
        if (activeSideId != null) return
        val side = sides.firstOrNull { it.id == id } ?: return
        val other = sides.firstOrNull { it.id != id } ?: return
        savedSource = settings.sourceLanguage.value
        savedTarget = settings.targetLanguage.value
        savedMic = settings.liveTranslationSource.value
        savedStream = settings.streamToGlasses.value

        settings.setSourceLanguage(side.languageCode)
        settings.setTargetLanguage(other.languageCode)
        settings.setLiveTranslationSource(side.mic)
        settings.setStreamToGlasses(true)

        seenIds.clear()
        seenIds.addAll(live.translatedPhrases.value.map { it.id })
        activeSideId = id
        status = "${side.name} listening\u2026"
        partialTranscript = ""

        collectJob?.cancel()
        collectJob = scope.launch {
            live.translatedPhrases.collect { phrases ->
                val fresh = phrases.filter {
                    it.id !in seenIds && it.translatedText != "Translating..."
                }
                if (fresh.isNotEmpty()) {
                    seenIds.addAll(fresh.map { it.id })
                    messages = messages + fresh.map {
                        Message(
                            id = it.id,
                            side = id,
                            original = it.originalText,
                            translated = it.translatedText,
                            languageCode = side.languageCode
                        )
                    }
                }
            }
        }
        scope.launch {
            partialJob?.cancel()
            partialJob = live.partialTranscript.collect { partialTranscript = it }
        }
        live.startLiveTranscription()
    }

    fun stop() {
        if (activeSideId == null) return
        live.stopLiveTranscription()
        collectJob?.cancel()
        collectJob = null
        partialJob?.cancel()
        partialJob = null
        savedSource?.let { settings.setSourceLanguage(it) }
        savedTarget?.let { settings.setTargetLanguage(it) }
        savedMic?.let { settings.setLiveTranslationSource(it) }
        settings.setStreamToGlasses(savedStream)
        activeSideId = null
        partialTranscript = ""
        status = "Hold a side to talk"
    }

    fun clearMessages() {
        messages = emptyList()
    }

    fun dispose() {
        stop()
    }

    private fun runOnMain(block: () -> Unit) {
        scope.launch(Dispatchers.Main) { block() }
    }
}

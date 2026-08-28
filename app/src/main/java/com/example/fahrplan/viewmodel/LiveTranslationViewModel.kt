package com.example.fahrplan.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fahrplan.manager.LiveTranscriptionManager
import com.example.fahrplan.manager.MicLoopbackManager
import com.example.fahrplan.repository.G1Repository
import com.example.fahrplan.services.TranslateService
import com.example.fahrplan.services.LocalWhisperTranscriber
import com.example.fahrplan.utils.textstabilizer.TranscriptStabilizer
import com.example.fahrplan.core.G1Event
import com.google.mlkit.nl.languageid.LanguageIdentification
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class LiveTranslationViewModel(
    application: Application,
    private val repository: G1Repository,
    private val settings: SettingsViewModel
) : AndroidViewModel(application) {

    private val localWhisperTranscriber = LocalWhisperTranscriber(viewModelScope, application, settings.apiKey.value)
    private val translateService = TranslateService(settings.apiKey.value, viewModelScope, application)
    val liveTranscriptionManager = LiveTranscriptionManager(application, viewModelScope, localWhisperTranscriber)

    val whisperError = localWhisperTranscriber.error
    val translatedPhrases = translateService.translatedPhrases
    val partialTranscript = localWhisperTranscriber.partialTranscript

    val isLocalModelInitializing = combine(
        localWhisperTranscriber.isLocalInitializing,
        translateService.isLocalInitializing
    ) { whisperInit, translateInit ->
        whisperInit || translateInit
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    // Error handling state for UI feedback
    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage = _errorMessage.asStateFlow()

    private var g1AudioJob: Job? = null
    private var liveTranscriptionDisplayJob: Job? = null
    private var lastSentToGlassesId: Long = 0

    private val languageIdentifier = LanguageIdentification.getClient()

    // NEW: Bulletproof character check for non-Latin languages
    private fun isExpectedLanguage(text: String, expectedLang: String): Boolean {
        // Extract the base 2-letter code (e.g., "th" from "th-TH")
        val code = expectedLang.lowercase().take(2)

        return when (code) {
            "th" -> text.any { it in '\u0E00'..'\u0E7F' } // Must contain Thai characters
            "ja" -> text.any { it in '\u3040'..'\u30FF' || it in '\u4E00'..'\u9FAF' }
            "ko" -> text.any { it in '\uAC00'..'\uD7AF' }
            "zh" -> text.any { it in '\u4E00'..'\u9FAF' }
            "ar" -> text.any { it in '\u0600'..'\u06FF' }
            "ru", "uk" -> text.any { it in '\u0400'..'\u04FF' }
            "hi" -> text.any { it in '\u0900'..'\u097F' }
            else -> true // For Latin languages (Spanish, French, English), let ML Kit decide
        }
    }

    private fun isGibberish(text: String): Boolean {
        val trimmed = text.trim().lowercase()

        // 1. Filter out text in brackets or parentheses (common for AI annotations/hallucinations)
        // e.g. "[inaudible]", "(silence)", "[music]"
        if ((trimmed.startsWith("[") && trimmed.endsWith("]")) ||
            (trimmed.startsWith("(") && trimmed.endsWith(")"))) {
            return true
        }

        // 2. Filter out heavy repetitions like "oh oh oh oh"
        val words = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size >= 3) {
            val firstWord = words[0]
            if (words.all { it == firstWord }) {
                return true
            }
        }

        // 3. Known "rubbish" markers if they appear in typical hallucination formats
        val rubbishMarkers = listOf("inaudible", "silence", "noise", "music", "background", "laughter")
        if (rubbishMarkers.any { trimmed.contains(it) && (trimmed.contains("[") || trimmed.contains("(")) }) {
            return true
        }

        return false
    }

    private val stabilizer = TranscriptStabilizer { chunk, remainder ->
        val sourceLang = settings.sourceLanguage.value
        val targetLang = settings.targetLanguage.value

        // 1. INSTANT CHECK: If it's supposed to be Thai but contains no Thai letters, drop it immediately!
        if (!isExpectedLanguage(chunk, sourceLang)) {
            Log.d("LiveTranslationVM", "Instant block: '$chunk' contains no characters for $sourceLang")
            localWhisperTranscriber.updateLiveText(remainder)
            return@TranscriptStabilizer
        }

        // 2. GIBBERISH CHECK: Drop hallucinated repetitions or annotations
        if (isGibberish(chunk)) {
            Log.d("LiveTranslationVM", "Gibberish block: '$chunk'")
            localWhisperTranscriber.updateLiveText(remainder)
            return@TranscriptStabilizer
        }

        // 3. ML KIT CHECK: Only needed if the language shares the English alphabet (like Spanish or French)
        languageIdentifier.identifyLanguage(chunk)
            .addOnSuccessListener { languageCode ->
                val detected = languageCode.lowercase()
                val expectedBase = sourceLang.lowercase().take(2)

                // If we want Spanish ("es") but ML Kit is highly confident it's English ("en")
                if (detected != "und" && expectedBase != "en" && detected == "en") {
                    Log.d("LiveTranslationVM", "ML Kit blocked English hallucination. Expected $sourceLang. Text: '$chunk'")
                    localWhisperTranscriber.updateLiveText(remainder)
                    return@addOnSuccessListener
                }

                // If it passes both checks, send it to the translator!
                translateService.queueTranslation(chunk, sourceLang, targetLang)
                localWhisperTranscriber.updateLiveText(remainder)
            }
            .addOnFailureListener {
                // If ML Kit crashes, translate it safely anyway
                translateService.queueTranslation(chunk, sourceLang, targetLang)
                localWhisperTranscriber.updateLiveText(remainder)
            }
    }

    init {
        // Always default to PHONE when this page is loaded
        settings.setLiveTranslationSource(MicLoopbackManager.AudioSource.PHONE)

        settings.apiKey
            .onEach { key -> 
                localWhisperTranscriber.apiKey = key
                translateService.apiKey = key
            }
            .launchIn(viewModelScope)

        settings.audioGain
            .onEach { gain -> liveTranscriptionManager.audioGain = gain }
            .launchIn(viewModelScope)

        settings.isRNNoiseEnabled
            .onEach { enabled -> liveTranscriptionManager.rnNoiseEnabled = enabled }
            .launchIn(viewModelScope)

        settings.isDeepFilterEnabled
            .onEach { enabled -> liveTranscriptionManager.deepFilterEnabled = enabled }
            .launchIn(viewModelScope)

        settings.whisperModel
            .onEach { model -> localWhisperTranscriber.model = model }
            .launchIn(viewModelScope)

        settings.translateModel
            .onEach { model -> translateService.model = model }
            .launchIn(viewModelScope)

        settings.vadSensitivity
            .onEach { sensitivity -> 
                localWhisperTranscriber.vadSensitivity = sensitivity 
                if (liveTranscriptionManager.isListening.value) {
                    stopLiveTranscription()
                    startLiveTranscription()
                }
            }
            .launchIn(viewModelScope)

        settings.isCloudVadEnabled
            .onEach { enabled -> localWhisperTranscriber.isCloudVadEnabled = enabled }
            .launchIn(viewModelScope)

        settings.vadSilenceFrames
            .onEach { frames -> localWhisperTranscriber.vadSilenceFrames = frames }
            .launchIn(viewModelScope)

        settings.debounceDelayMs
            .onEach { delayMs -> stabilizer.debounceDelayMs = delayMs }
            .launchIn(viewModelScope)

        localWhisperTranscriber.partialTranscript
            .onEach { text ->
                val currentLang = settings.sourceLanguage.value
                stabilizer.processTranscript(text, currentLang, viewModelScope)
            }
            .launchIn(viewModelScope)

        translateService.translatedPhrases
            .onEach { phrases ->
                if (settings.streamToGlasses.value && phrases.isNotEmpty()) {
                    val last = phrases.last()

                    if (last.id != lastSentToGlassesId && last.translatedText != "Translating...") {
                        repository.displayManager.enqueue(last.translatedText)
                        lastSentToGlassesId = last.id
                    }

                    if (phrases.size >= 2) {
                        val prev = phrases[phrases.size - 2]
                        if (prev.translatedText.endsWith("(corrected)")) {
                            repository.displayManager.enqueue(prev.translatedText)
                        }
                    }
                }
            }.launchIn(viewModelScope)

        viewModelScope.launch {
            repository.isConnected.flatMapLatest { isConnected ->
                if (isConnected) {
                    repository.connectedG1?.deviceEvents ?: emptyFlow()
                } else {
                    emptyFlow()
                }
            }.collect { event ->
                if (settings.liveTranslationSource.value != MicLoopbackManager.AudioSource.GLASSES) {
                    return@collect
                }

                if (event is G1Event.OpenDashboard) {
                    delay(500)
                    startLiveTranscription()
                } else if (event is G1Event.TouchpadDoubleTap || event is G1Event.TouchpadTripleTap) {
                    stopLiveTranscription()
                }
            }
        }
    }

    fun startLiveTranscription() {
        stabilizer.clear()
        lastSentToGlassesId = 0
        localWhisperTranscriber.sourceLanguage = settings.sourceLanguage.value

        val g1 = repository.connectedG1
        val source = settings.liveTranslationSource.value
        liveTranscriptionManager.activeSource = source

        if (source == MicLoopbackManager.AudioSource.GLASSES) {
            if (g1 == null) {
                _errorMessage.value = "Failed to start: Glasses not connected."
                return
            }

            g1AudioJob?.cancel()
            g1AudioJob = viewModelScope.launch {
                try {
                    g1.setMicrophoneHeadLift(true)
                    g1.startEvenAIMode()

                    val sourceLang = settings.sourceLanguage.value.uppercase()
                    val targetLang = settings.targetLanguage.value.uppercase()
                    val text = listOf("Translating $sourceLang to $targetLang...")
                    g1.displayTextPage(text)

                    liveTranscriptionManager.glassesMicFlow = g1.micData

                    // Wait up to 3 seconds for the first packet to arrive
                    val firstPacket = withTimeoutOrNull(1500) {
                        g1.micData.first()
                    }

                    if (firstPacket == null) {
                        Log.e("LiveTranslationVM", "Glasses microphone failed to emit initial packets.")
                        _errorMessage.value = "Translation failed: No audio received from glasses."
                        g1.stopEvenAIMode()
                        return@launch
                    }


                    // Packets confirmed, safe to start listening/transcribing
                    liveTranscriptionManager.startListening()
                    repository.displayManager.setMicListening(true)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    Log.e("LiveTranslationVM", "Error starting transcription", e)
                    _errorMessage.value = "Error starting transcription: ${e.localizedMessage ?: "Unknown error"}"
                    g1.stopEvenAIMode()
                }
            }
        } else {
            liveTranscriptionManager.startListening()
        }

        liveTranscriptionDisplayJob?.cancel()
        liveTranscriptionDisplayJob = viewModelScope.launch {
            while (this.isActive) {
                if (translateService.translatedPhrases.value.isEmpty()) {
                    //repository.displayManager.enqueue("Listening...")
                }
                delay(5000.milliseconds)
            }
        }
    }

    fun clearError() {
        _errorMessage.value = null
    }

    fun stopLiveTranscription() {
        val source = liveTranscriptionManager.activeSource
        liveTranscriptionManager.stopListening()
        repository.displayManager.setMicListening(false)
        liveTranscriptionDisplayJob?.cancel()
        liveTranscriptionDisplayJob = null
        if (source == MicLoopbackManager.AudioSource.GLASSES) {
            g1AudioJob?.cancel()
            g1AudioJob = viewModelScope.launch { repository.connectedG1?.stopEvenAIMode() }
            this.clearLiveTranscription()
        }
    }

    fun clearLiveTranscription() {
        stabilizer.clear()
        lastSentToGlassesId = 0
        localWhisperTranscriber.clearLive()
        translateService.clear()
        repository.displayManager.clear()
    }

    override fun onCleared() {
        super.onCleared()
        liveTranscriptionManager.release()
        languageIdentifier.close()
    }
}
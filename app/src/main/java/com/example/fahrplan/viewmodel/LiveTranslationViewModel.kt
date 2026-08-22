package com.example.fahrplan.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fahrplan.manager.LiveTranscriptionManager
import com.example.fahrplan.manager.MicLoopbackManager
import com.example.fahrplan.repository.G1Repository
import com.example.fahrplan.services.TranslateService
import com.example.fahrplan.services.WhisperTranscriber
import com.example.fahrplan.utils.TranscriptStabilizer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

class LiveTranslationViewModel(
    application: Application,
    private val repository: G1Repository,
    private val settings: SettingsViewModel
) : AndroidViewModel(application) {

    private val whisperTranscriber = WhisperTranscriber(viewModelScope)
    private val translateService = TranslateService(WhisperTranscriber.OPENAI_API_KEY, viewModelScope)
    val liveTranscriptionManager = LiveTranscriptionManager(application, viewModelScope, whisperTranscriber)

    val whisperError = whisperTranscriber.error
    val translatedPhrases = translateService.translatedPhrases
    val partialTranscript = whisperTranscriber.partialTranscript

    private var g1AudioJob: Job? = null
    private var liveTranscriptionDisplayJob: Job? = null
    private var lastSentToGlassesId: Long = 0

    private val stabilizer = TranscriptStabilizer { chunk, remainder ->
        translateService.queueTranslation(chunk, settings.sourceLanguage.value, settings.targetLanguage.value)
        whisperTranscriber.updateLiveText(remainder)
    }

    init {
        // 1. Send all partial text to the stabilizer (it handles timing and deduplication internally)
        whisperTranscriber.partialTranscript
            .onEach { text ->
                val currentLang = settings.sourceLanguage.value
                stabilizer.processTranscript(text, currentLang, viewModelScope)
            }
            .launchIn(viewModelScope)

        // 2. Stream finalized translations to glasses HUD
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
    }

    fun startLiveTranscription() {
        stabilizer.clear()
        lastSentToGlassesId = 0
        whisperTranscriber.sourceLanguage = settings.sourceLanguage.value

        val g1 = repository.connectedG1
        if (settings.liveTranslationSource.value == MicLoopbackManager.AudioSource.GLASSES && g1 != null) {
            g1AudioJob?.cancel()
            g1AudioJob = viewModelScope.launch {
                g1.startEvenAIMode()
                liveTranscriptionManager.glassesMicFlow = g1.micData
                liveTranscriptionManager.startListening()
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

    fun stopLiveTranscription() {
        liveTranscriptionManager.stopListening()
        liveTranscriptionDisplayJob?.cancel()
        liveTranscriptionDisplayJob = null
        if (settings.liveTranslationSource.value == MicLoopbackManager.AudioSource.GLASSES) {
            g1AudioJob?.cancel()
            g1AudioJob = viewModelScope.launch { repository.connectedG1?.stopEvenAIMode() }
            this.clearLiveTranscription();
        }
    }

    fun clearLiveTranscription() {
        stabilizer.clear()
        lastSentToGlassesId = 0
        whisperTranscriber.clearLive()
        translateService.clear()
        repository.displayManager.clear()
    }

    override fun onCleared() {
        super.onCleared()
        liveTranscriptionManager.release()
    }
}
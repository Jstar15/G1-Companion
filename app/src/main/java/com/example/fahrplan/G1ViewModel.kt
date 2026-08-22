package com.example.fahrplan

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fahrplan.core.G1
import com.example.fahrplan.manager.G1DisplayManager
import com.example.fahrplan.manager.LiveTranscriptionManager
import com.example.fahrplan.manager.MicLoopbackManager
import com.example.fahrplan.services.TranslateService
import com.example.fahrplan.services.WhisperTranscriber
import kotlinx.coroutines.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class G1ViewModel(application: Application) : AndroidViewModel(application) {
    private val _isConnected = MutableStateFlow(false)
    val isConnected = _isConnected.asStateFlow()

    private val _isConnecting = MutableStateFlow(false)
    val isConnecting = _isConnecting.asStateFlow()

    private var connectedG1: G1? = null
    val micLoopbackManager = MicLoopbackManager(application, viewModelScope)
    private var testDisplayJob: Job? = null
    private var g1AudioJob: Job? = null
    private var liveTranscriptionDisplayJob: Job? = null

    private val whisperTranscriber = WhisperTranscriber(viewModelScope)
    private val translateService = TranslateService(WhisperTranscriber.OPENAI_API_KEY, viewModelScope)
    val liveTranscriptionManager = LiveTranscriptionManager(application, viewModelScope, whisperTranscriber)
    private val displayManager = G1DisplayManager(viewModelScope)

    val whisperError = whisperTranscriber.error
    val translatedPhrases = translateService.translatedPhrases
    val partialTranscript = whisperTranscriber.partialTranscript

    private val _sourceLanguage = MutableStateFlow("th")
    val sourceLanguage = _sourceLanguage.asStateFlow()

    private val _targetLanguage = MutableStateFlow("en")
    val targetLanguage = _targetLanguage.asStateFlow()

    private val _streamToGlasses = MutableStateFlow(false)
    val streamToGlasses = _streamToGlasses.asStateFlow()

    private val _isNoiseReductionEnabled = MutableStateFlow(true)
    val isNoiseReductionEnabled = _isNoiseReductionEnabled.asStateFlow()

    private val _whisperModel = MutableStateFlow("gpt-realtime-2.1-mini")
    val whisperModel = _whisperModel.asStateFlow()

    private val _translateModel = MutableStateFlow("gpt-4o-mini")
    val translateModel = _translateModel.asStateFlow()

    private val _audioSource = MutableStateFlow(MicLoopbackManager.AudioSource.PHONE)
    val audioSource = _audioSource.asStateFlow()

    private val _liveTranslationSource = MutableStateFlow(MicLoopbackManager.AudioSource.PHONE)
    val liveTranslationSource = _liveTranslationSource.asStateFlow()

    val whisperModelOptions = listOf(
        "gpt-realtime-2.1-mini",
        "gpt-realtime",
        "gpt-realtime-1.5",
        "gpt-realtime-mini"
    )

    val translateModelOptions = listOf(
        "gpt-4o-mini",
        "gpt-4o"
    )

    val supportedLanguages = mapOf(
        "English" to "en", "Spanish" to "es", "German" to "de", "French" to "fr",
        "Italian" to "it", "Chinese" to "zh", "Japanese" to "ja", "Korean" to "ko", "Thai" to "th"
    )

    private var lastCommittedText = ""
    private var lastSentToGlassesId: Long = 0

    init {
        // Optimized Thai Stabilizer Logic with Deduplication
        whisperTranscriber.partialTranscript
            .onEach { text ->
                if (text.isEmpty() || text == lastCommittedText) return@onEach
                
                val segments = text.trim().split(Regex("[\\s+.?!]")).filter { it.isNotEmpty() }
                val hasHardPunctuation = text.contains(Regex("[.?!]"))

                // Logic: Wait for 3 segments, then split off the first 2. 
                if (segments.size >= 3) {
                    val toCommit = segments.take(2).joinToString(" ")
                    val secondSegment = segments[1]
                    val searchStart = text.indexOf(segments[0])
                    val firstTwoEndIndex = text.indexOf(secondSegment, searchStart) + secondSegment.length
                    val remainder = text.substring(firstTwoEndIndex).trim()
                    
                    commitAndKeep(toCommit, remainder)
                } else if (hasHardPunctuation) {
                    commitAndKeep(text, "")
                } else if (text.length >= 100) {
                    commitAndKeep(text, "")
                }
            }.launchIn(viewModelScope)

        // Stream results to glasses HUD (Handles both new text and corrections)
        translateService.translatedPhrases
            .onEach { phrases ->
                if (_streamToGlasses.value && phrases.isNotEmpty()) {
                    val last = phrases.last()
                    
                    // 1. Send newest translation
                    if (last.id != lastSentToGlassesId && last.translatedText != "Translating...") {
                        displayManager.enqueue(last.translatedText)
                        lastSentToGlassesId = last.id
                    }
                    
                    // 2. Handle potential correction of the second-to-last item
                    if (phrases.size >= 2) {
                        val prev = phrases[phrases.size - 2]
                        if (prev.translatedText.endsWith("(corrected)")) {
                            Log.d("G1ViewModel", "Pushing correction to glasses: ${prev.translatedText}")
                            displayManager.enqueue(prev.translatedText)
                        }
                    }
                }
            }.launchIn(viewModelScope)
    }

    private fun commitAndKeep(chunk: String, remainder: String) {
        val trimmedChunk = chunk.trim()
        if (trimmedChunk.isEmpty() || trimmedChunk == lastCommittedText) return
        
        lastCommittedText = trimmedChunk
        translateService.queueTranslation(trimmedChunk, _sourceLanguage.value, _targetLanguage.value)
        whisperTranscriber.updateLiveText(remainder)
    }

    fun startLiveTranscription() {
        lastCommittedText = ""
        lastSentToGlassesId = 0
        whisperTranscriber.sourceLanguage = _sourceLanguage.value

        val g1 = connectedG1
        if (_liveTranslationSource.value == MicLoopbackManager.AudioSource.GLASSES && g1 != null) {
            g1AudioJob?.cancel()
            g1AudioJob = viewModelScope.launch {
                Log.d("G1ViewModel", "Starting glasses mic for translation (AI Mode)...")
                g1.startEvenAIMode()
                liveTranscriptionManager.glassesMicFlow = g1.micData
                liveTranscriptionManager.startListening()
            }
        } else {
            liveTranscriptionManager.startListening()
        }

        // Keep-alive heartbeat for HUD during translation
        liveTranscriptionDisplayJob?.cancel()
        liveTranscriptionDisplayJob = viewModelScope.launch {
            while (this.isActive) {
                // If no translations have arrived, show a subtle heartbeat
                // This prevents the glasses from entering power-save or dashboard mode
                if (translateService.translatedPhrases.value.isEmpty()) {
                    displayManager.enqueue("Listening...")
                }
                delay(5000.milliseconds)
            }
        }
    }

    fun stopLiveTranscription() {
        liveTranscriptionManager.stopListening()
        liveTranscriptionDisplayJob?.cancel()
        liveTranscriptionDisplayJob = null
        if (_liveTranslationSource.value == MicLoopbackManager.AudioSource.GLASSES) {
            g1AudioJob?.cancel()
            g1AudioJob = viewModelScope.launch {
                connectedG1?.stopEvenAIMode()
            }
        }
    }
    fun setSourceLanguage(code: String) { _sourceLanguage.value = code }
    fun setTargetLanguage(code: String) { _targetLanguage.value = code }
    fun setStreamToGlasses(enabled: Boolean) { _streamToGlasses.value = enabled }
    fun setNoiseReductionEnabled(enabled: Boolean) {
        _isNoiseReductionEnabled.value = enabled
        liveTranscriptionManager.rnNoiseEnabled = enabled
    }

    fun setWhisperModel(model: String) {
        _whisperModel.value = model
        whisperTranscriber.model = model
    }

    fun setTranslateModel(model: String) {
        _translateModel.value = model
        translateService.model = model
    }

    fun setAudioSource(source: MicLoopbackManager.AudioSource) {
        _audioSource.value = source
        micLoopbackManager.activeSource = source
    }

    fun setLiveTranslationSource(source: MicLoopbackManager.AudioSource) {
        _liveTranslationSource.value = source
        liveTranscriptionManager.activeSource = source
    }

    fun clearLiveTranscription() {
        lastCommittedText = ""
        lastSentToGlassesId = 0
        whisperTranscriber.clearLive()
        translateService.clear()
        displayManager.clear()
    }

    fun connectToGlasses() {
        viewModelScope.launch {
            if (_isConnected.value || _isConnecting.value) return@launch
            _isConnecting.value = true
            G1.find(15.seconds).firstOrNull()?.let { found ->
                if (found.connect(getApplication(), viewModelScope)) {
                    connectedG1 = found
                    displayManager.setG1(found)
                    _isConnected.value = true
                }
            }
            _isConnecting.value = false
        }
    }

    fun startMicRecording() {
        val g1 = connectedG1
        if (_audioSource.value == MicLoopbackManager.AudioSource.GLASSES && g1 != null) {
            viewModelScope.launch {
                Log.d("G1ViewModel", "Starting glasses mic in AI Mode...")
                g1.startEvenAIMode()
                micLoopbackManager.glassesMicFlow = g1.micData
                micLoopbackManager.startRecording()
            }
        } else {
            micLoopbackManager.startRecording()
        }

        // TEST: Send random characters to glasses display during recording
        testDisplayJob?.cancel()
        testDisplayJob = viewModelScope.launch {
            val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
            while (this.isActive) {
                val randomText = (1..5).map { chars.random() }.joinToString("")
                displayManager.enqueue("REC: $randomText")
                delay(2000.milliseconds)
            }
        }
    }

    fun stopMicRecording() {
        micLoopbackManager.stopRecording()
        testDisplayJob?.cancel()
        testDisplayJob = null
        if (_audioSource.value == MicLoopbackManager.AudioSource.GLASSES) {
            viewModelScope.launch {
                connectedG1?.stopEvenAIMode()
            }
        }
    }
    fun startMicPlayback() = micLoopbackManager.startPlayback()
    fun stopMicPlayback() = micLoopbackManager.stopPlayback()

    override fun onCleared() {
        super.onCleared()
        liveTranscriptionManager.release()
        displayManager.setG1(null)
        viewModelScope.launch { connectedG1?.disconnect() }
    }
}

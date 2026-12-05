package com.example.fahrplan.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fahrplan.controller.LiveTranscriptionController
import com.example.fahrplan.controller.MicLoopbackController
import com.example.fahrplan.core.G1Event
import com.example.fahrplan.transcribe.CloudWhisperTranscriber
import com.example.fahrplan.transcribe.NativeSpeechTranscriber
import com.example.fahrplan.transcribe.TranscriberEngine
import com.example.fahrplan.translator.TranslatedPhrase
import com.example.fahrplan.translator.TranslationEngine
import com.example.fahrplan.repository.G1Repository
import com.example.fahrplan.utils.TranscriptProcessor
import com.example.fahrplan.utils.TtsManager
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

    private val cloudWhisperTranscriber = CloudWhisperTranscriber(viewModelScope, settings.apiKey.value)
    private val nativeSpeechTranscriber = NativeSpeechTranscriber(viewModelScope, application)

    private val activeTranscriberFlow = settings.whisperModel.map { model ->
        if (model.startsWith("Native", ignoreCase = true)) {
            nativeSpeechTranscriber
        } else {
            cloudWhisperTranscriber
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, cloudWhisperTranscriber)

    private val activeTranscriber: TranscriberEngine
        get() = activeTranscriberFlow.value

    private val translationEngine = TranslationEngine(settings.apiKey.value, viewModelScope, application)
    val liveTranscriptionController = LiveTranscriptionController(application, viewModelScope, activeTranscriber)

    val whisperError = activeTranscriberFlow.flatMapLatest { it.error }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val translatedPhrases = translationEngine.translatedPhrases

    val partialTranscript = activeTranscriberFlow.flatMapLatest { it.partialTranscript }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val isLocalModelInitializing = combine(
        activeTranscriberFlow.flatMapLatest { it.isLocalInitializing },
        translationEngine.isLocalInitializing
    ) { whisperInit, translateInit ->
        whisperInit || translateInit
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val ttsManager = TtsManager(application)
    val isSpeaking = ttsManager.isSpeaking

    // Error handling state for UI feedback
    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage = _errorMessage.asStateFlow()

    private var g1AudioJob: Job? = null
    private var liveTranscriptionDisplayJob: Job? = null
    private var lastSentToGlassesId: Long = 0
    private var lastHeadUpTriggerMs: Long = 0L

    private val languageIdentifier = LanguageIdentification.getClient()

    private val stabilizer = TranscriptProcessor.createStabilizer(
        sourceLangSupplier = { settings.sourceLanguage.value },
        onValidChunk = { chunk, remainder ->
            val sourceLang = settings.sourceLanguage.value
            val targetLang = settings.targetLanguage.value

            languageIdentifier.identifyLanguage(chunk)
                .addOnSuccessListener { languageCode ->
                    val detected = languageCode.lowercase()
                    val expectedBase = sourceLang.lowercase().take(2)

                    if (detected != "und" && expectedBase != "en" && detected == "en") {
                        Log.d("LiveTranslationVM", "ML Kit blocked English hallucination. Expected $sourceLang. Text: '$chunk'")
                        activeTranscriber.updateLiveText(remainder)
                        return@addOnSuccessListener
                    }

                    translationEngine.queueTranslation(chunk, sourceLang, targetLang)
                    activeTranscriber.updateLiveText(remainder)
                }
                .addOnFailureListener {
                    translationEngine.queueTranslation(chunk, sourceLang, targetLang)
                    activeTranscriber.updateLiveText(remainder)
                }
        },
        onDropChunk = { remainder ->
            activeTranscriber.updateLiveText(remainder)
        }
    )

    init {
        // Always default to PHONE when this page is loaded
        settings.setLiveTranslationSource(MicLoopbackController.AudioSource.PHONE)

        settings.sourceLanguage
            .onEach { lang ->
                cloudWhisperTranscriber.sourceLanguage = lang
                nativeSpeechTranscriber.sourceLanguage = lang
                if (liveTranscriptionController.isListening.value) {
                    stabilizer.clear()
                    activeTranscriber.clearLive()
                }
            }
            .launchIn(viewModelScope)

        settings.targetLanguage
            .onEach {
                if (liveTranscriptionController.isListening.value) {
                    stabilizer.clear()
                    activeTranscriber.clearLive()
                }
            }
            .launchIn(viewModelScope)

        combine(settings.sourceLanguage, settings.targetLanguage) { src, tgt ->
            src to tgt
        }.onEach { (src, tgt) ->
            if (liveTranscriptionController.isListening.value && settings.streamToGlasses.value) {
                repository.displayManager.enqueue("--> ${src.uppercase()} -> ${tgt.uppercase()}")
            }
        }.launchIn(viewModelScope)

        settings.apiKey
            .onEach { key -> 
                cloudWhisperTranscriber.apiKey = key
                translationEngine.apiKey = key
            }
            .launchIn(viewModelScope)

        settings.audioGain
            .onEach { gain -> liveTranscriptionController.audioGain = gain }
            .launchIn(viewModelScope)

        settings.isHighPassEnabled
            .onEach { enabled -> liveTranscriptionController.highPassEnabled = enabled }
            .launchIn(viewModelScope)

        settings.isRNNoiseEnabled
            .onEach { enabled -> liveTranscriptionController.rnNoiseEnabled = enabled }
            .launchIn(viewModelScope)

        settings.isDeepFilterEnabled
            .onEach { enabled -> liveTranscriptionController.deepFilterEnabled = enabled }
            .launchIn(viewModelScope)

        settings.deepFilterStrength
            .onEach { strength -> liveTranscriptionController.deepFilterStrength = strength }
            .launchIn(viewModelScope)

        settings.isHardwareNSEnabled
            .onEach { enabled -> liveTranscriptionController.hardwareNSEnabled = enabled }
            .launchIn(viewModelScope)

        settings.isHardwareAGCEnabled
            .onEach { enabled -> liveTranscriptionController.hardwareAGCEnabled = enabled }
            .launchIn(viewModelScope)

        settings.whisperModel
            .onEach { model ->
                val engine = if (model.startsWith("Native", ignoreCase = true)) nativeSpeechTranscriber else cloudWhisperTranscriber
                engine.model = model
                liveTranscriptionController.transcriber = engine
            }
            .launchIn(viewModelScope)

        settings.translateModel
            .onEach { model -> translationEngine.model = model }
            .launchIn(viewModelScope)

        settings.vadSensitivity
            .onEach { sensitivity -> 
                cloudWhisperTranscriber.vadSensitivity = sensitivity 
                nativeSpeechTranscriber.vadSensitivity = sensitivity
                if (liveTranscriptionController.isListening.value) {
                    stopLiveTranscription()
                    startLiveTranscription()
                }
            }
            .launchIn(viewModelScope)

        settings.isCloudVadEnabled
            .onEach { enabled -> 
                cloudWhisperTranscriber.isCloudVadEnabled = enabled 
                nativeSpeechTranscriber.isCloudVadEnabled = enabled
            }
            .launchIn(viewModelScope)

        settings.vadSilenceFrames
            .onEach { frames -> 
                cloudWhisperTranscriber.vadSilenceFrames = frames 
                nativeSpeechTranscriber.vadSilenceFrames = frames
            }
            .launchIn(viewModelScope)

        settings.debounceDelayMs
            .onEach { delayMs -> stabilizer.debounceDelayMs = delayMs }
            .launchIn(viewModelScope)

        partialTranscript
            .onEach { text ->
                val currentLang = settings.sourceLanguage.value
                stabilizer.processTranscript(text, currentLang, viewModelScope)
            }
            .launchIn(viewModelScope)

        translationEngine.translatedPhrases
            .onEach { phrases ->
                if (settings.streamToGlasses.value && phrases.isNotEmpty()) {
                    val last = phrases.last()

                    if (last.id != lastSentToGlassesId && last.translatedText != "Translating...") {
                        repository.displayManager.updateTranslateResult(last.translatedText)
                        lastSentToGlassesId = last.id
                    }

                    if (phrases.size >= 2) {
                        val prev = phrases[phrases.size - 2]
                        if (prev.translatedText.endsWith("(corrected)")) {
                            repository.displayManager.updateTranslateResult(prev.translatedText)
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
                val src = settings.liveTranslationSource.value
                if (src != MicLoopbackController.AudioSource.GLASSES && src != MicLoopbackController.AudioSource.BLUETOOTH) {
                    return@collect
                }

                if (event is G1Event.OpenDashboard) {
                    val now = System.currentTimeMillis()
                    if (!liveTranscriptionController.isListening.value && now - lastHeadUpTriggerMs > 2000L) {
                        lastHeadUpTriggerMs = now
                        delay(400)
                        if (!liveTranscriptionController.isListening.value) {
                            startLiveTranscription()
                        }
                    }
                } else if (event is G1Event.TouchpadDoubleTap || event is G1Event.TouchpadTripleTap) {
                    if (liveTranscriptionController.isListening.value) {
                        stopLiveTranscription()
                    }
                }
            }
        }
    }

    fun startLiveTranscription() {
        stabilizer.clear()
        lastSentToGlassesId = 0
        activeTranscriber.sourceLanguage = settings.sourceLanguage.value

        val g1 = repository.connectedG1
        val source = settings.liveTranslationSource.value
        liveTranscriptionController.activeSource = source
        liveTranscriptionController.preferredBluetoothDeviceId = settings.selectedBluetoothMicId.value

        if (source == MicLoopbackController.AudioSource.GLASSES) {
            if (g1 == null) {
                _errorMessage.value = "Failed to start: Glasses not connected."
                return
            }

            g1AudioJob?.cancel()
            g1AudioJob = viewModelScope.launch {
                try {
                    g1.setMicrophoneHeadLift(true)

                    val sourceLang = settings.sourceLanguage.value
                    val targetLang = settings.targetLanguage.value
                    if (settings.streamToGlasses.value) {
                        repository.displayManager.startNativeTranslateMode(sourceLang, targetLang)
                    }
                    g1.setMicEnabled(true)

                    liveTranscriptionController.glassesMicFlow = g1.micData

                    val firstPacket = withTimeoutOrNull(1500) {
                        g1.micData.first()
                    }

                    if (firstPacket == null) {
                        Log.e("LiveTranslationVM", "Glasses microphone failed to emit initial packets.")
                        _errorMessage.value = "Translation failed: No audio received from glasses."
                        g1.setMicEnabled(false)
                        repository.displayManager.stopNativeMode()
                        return@launch
                    }

                    liveTranscriptionController.startListening()
                    repository.displayManager.setMicListening(true)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    Log.e("LiveTranslationVM", "Error starting transcription", e)
                    _errorMessage.value = "Error starting transcription: ${e.localizedMessage ?: "Unknown error"}"
                    g1.setMicEnabled(false)
                    repository.displayManager.stopNativeMode()
                }
            }
        } else {
            if (settings.streamToGlasses.value) {
                g1AudioJob?.cancel()
                g1AudioJob = viewModelScope.launch {
                    val sourceLang = settings.sourceLanguage.value
                    val targetLang = settings.targetLanguage.value
                    repository.displayManager.startNativeTranslateMode(sourceLang, targetLang)
                }
            }
            liveTranscriptionController.startListening()
        }

        liveTranscriptionDisplayJob?.cancel()
        liveTranscriptionDisplayJob = viewModelScope.launch {
            while (this.isActive) {
                delay(5000.milliseconds)
            }
        }
    }

    fun clearError() {
        _errorMessage.value = null
    }

    fun stopLiveTranscription() {
        val source = liveTranscriptionController.activeSource
        liveTranscriptionController.stopListening()
        repository.displayManager.setMicListening(false)
        repository.displayManager.stopNativeMode()
        liveTranscriptionDisplayJob?.cancel()
        liveTranscriptionDisplayJob = null
        if (source == MicLoopbackController.AudioSource.GLASSES) {
            g1AudioJob?.cancel()
            g1AudioJob = viewModelScope.launch { repository.connectedG1?.setMicEnabled(false) }
            this.clearLiveTranscription()
        }
    }

    fun clearLiveTranscription() {
        stabilizer.clear()
        lastSentToGlassesId = 0
        cloudWhisperTranscriber.clearLive()
        nativeSpeechTranscriber.clearLive()
        translationEngine.clear()
        repository.displayManager.clear()
    }

    fun speakPhrase(phrase: TranslatedPhrase, targetLang: String) {
        val textToSpeak = phrase.translatedText.trim()
        if (textToSpeak.isEmpty() || textToSpeak == "Translating...") return

        if (ttsManager.isSpeaking.value) {
            ttsManager.stop()
        } else {
            ttsManager.setOutputTarget(TtsManager.AudioOutputTarget.SPEAKER)
            ttsManager.speak(textToSpeak, targetLang)
        }
    }

    override fun onCleared() {
        super.onCleared()
        ttsManager.release()
        liveTranscriptionController.release()
        cloudWhisperTranscriber.release()
        nativeSpeechTranscriber.release()
        languageIdentifier.close()
    }
}

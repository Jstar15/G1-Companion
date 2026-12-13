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
import com.example.fahrplan.repository.G1Repository
import com.example.fahrplan.utils.TranscriptProcessor
import com.google.mlkit.nl.languageid.LanguageIdentification
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalCoroutinesApi::class)
class LiveTranscriptionViewModel(
    application: Application,
    private val repository: G1Repository,
    private val settings: SettingsViewModel
) : AndroidViewModel(application) {

    private val cloudWhisperTranscriber = CloudWhisperTranscriber(viewModelScope, settings.apiKey.value)
    private val nativeSpeechTranscriber = NativeSpeechTranscriber(viewModelScope, application)
    private val zipformerThaiTranscriber = com.example.fahrplan.transcribe.SherpaZipformerThaiTranscriber(
        viewModelScope, application, com.example.fahrplan.download.ZipformerModelSpec.THAI
    )
    private val zipformerEnglishTranscriber = com.example.fahrplan.transcribe.SherpaZipformerThaiTranscriber(
        viewModelScope, application, com.example.fahrplan.download.ZipformerModelSpec.ENGLISH
    )

    private fun resolveTranscriber(model: String): TranscriberEngine = when {
        model == SettingsViewModel.MODEL_OFFLINE_THAI_ZIPFORMER -> zipformerThaiTranscriber
        model == SettingsViewModel.MODEL_OFFLINE_ENGLISH_ZIPFORMER -> zipformerEnglishTranscriber
        model.startsWith("Native", ignoreCase = true) -> nativeSpeechTranscriber
        else -> cloudWhisperTranscriber
    }

    private val activeTranscriberFlow = settings.whisperModel.map { model ->
        resolveTranscriber(model)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, cloudWhisperTranscriber)

    private val activeTranscriber: TranscriberEngine
        get() = activeTranscriberFlow.value

    val liveTranscriptionController = LiveTranscriptionController(application, viewModelScope, activeTranscriber)

    val whisperError = activeTranscriberFlow.flatMapLatest { it.error }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _transcribedPhrases = MutableStateFlow<List<TranslatedPhrase>>(emptyList())
    val transcribedPhrases = _transcribedPhrases.asStateFlow()

    val partialTranscript = activeTranscriberFlow.flatMapLatest { it.partialTranscript }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val isLocalModelInitializing = activeTranscriberFlow.flatMapLatest { it.isLocalInitializing }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    // Error handling state for UI feedback
    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage = _errorMessage.asStateFlow()

    private var g1AudioJob: Job? = null
    private var lastSentToGlassesId: Long = 0
    private var lastHeadUpTriggerMs: Long = 0L

    private val languageIdentifier = LanguageIdentification.getClient()

    private fun dispatchValidChunk(chunk: String, sourceLang: String) {
        val trimmedChunk = chunk.trim()
        if (trimmedChunk.isEmpty()) return

        fun appendPhrase() {
            val phrase = TranslatedPhrase(
                originalText = trimmedChunk,
                translatedText = trimmedChunk,
                confidence = "high"
            )
            _transcribedPhrases.value = _transcribedPhrases.value + phrase
        }

        val expectedBase = sourceLang.lowercase().take(2)
        if (expectedBase == "en") {
            appendPhrase()
            return
        }

        languageIdentifier.identifyLanguage(trimmedChunk)
            .addOnSuccessListener { languageCode ->
                val detected = languageCode.lowercase()
                if (detected != "und" && detected == "en") {
                    Log.d("LiveTranscriptionVM", "ML Kit blocked English hallucination. Expected $sourceLang. Text: '$trimmedChunk'")
                    return@addOnSuccessListener
                }
                appendPhrase()
            }
            .addOnFailureListener {
                appendPhrase()
            }
    }

    private val stabilizer = TranscriptProcessor.createStabilizer(
        sourceLangSupplier = { settings.sourceLanguage.value },
        onValidChunk = { chunk, remainder ->
            activeTranscriber.updateLiveText(remainder)
            dispatchValidChunk(chunk, settings.sourceLanguage.value)
        },
        onDropChunk = { remainder ->
            activeTranscriber.updateLiveText(remainder)
        }
    )

    init {
        nativeSpeechTranscriber.onFinalPhrase = { finalized ->
            val clean = finalized.trim()
            val sourceLang = settings.sourceLanguage.value
            stabilizer.clear()
            if (clean.isNotEmpty() &&
                TranscriptProcessor.isExpectedLanguage(clean, sourceLang) &&
                !TranscriptProcessor.isGibberish(clean)
            ) {
                dispatchValidChunk(clean, sourceLang)
            }
        }
        settings.isAutoAdaptiveAudioEnabled
            .onEach { liveTranscriptionController.autoAdaptiveAudioEnabled = it }
            .launchIn(viewModelScope)
        settings.isNeuralAdaptiveAudioEnabled
            .onEach { liveTranscriptionController.neuralAdaptiveAudioEnabled = it }
            .launchIn(viewModelScope)
        settings.developerMode
            .onEach { liveTranscriptionController.telemetryEnabled = it }
            .launchIn(viewModelScope)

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

        settings.apiKey
            .onEach { key -> cloudWhisperTranscriber.apiKey = key }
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
                val engine = resolveTranscriber(model)
                engine.model = model
                liveTranscriptionController.transcriber = engine
            }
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

        settings.debounceDelayMs
            .onEach { delayMs -> stabilizer.debounceDelayMs = delayMs }
            .launchIn(viewModelScope)

        partialTranscript
            .onEach { text ->
                val currentLang = settings.sourceLanguage.value
                stabilizer.processTranscript(text, currentLang, viewModelScope)
                if (settings.streamToGlasses.value && text.isNotBlank()) {
                    val history = _transcribedPhrases.value.takeLast(2).joinToString(" ") { it.translatedText }
                    repository.displayManager.updateTranscribeLive(history, text)
                }
            }
            .launchIn(viewModelScope)

        transcribedPhrases
            .onEach { phrases ->
                if (settings.streamToGlasses.value && phrases.isNotEmpty()) {
                    val last = phrases.last()
                    if (last.id != lastSentToGlassesId) {
                        val history = phrases.dropLast(1).takeLast(2).joinToString(" ") { it.translatedText }
                        repository.displayManager.updateTranscribeLive(history, last.translatedText)
                        lastSentToGlassesId = last.id
                    }
                }
            }.launchIn(viewModelScope)
    }

    fun startLiveTranscription() {
        stabilizer.clear()
        lastSentToGlassesId = 0
        activeTranscriber.sourceLanguage = settings.sourceLanguage.value

        val g1 = repository.connectedG1
        val source = settings.liveTranslationSource.value
        liveTranscriptionController.activeSource = source
        liveTranscriptionController.mixedPrimary = MicLoopbackController.AudioSource.PHONE
        liveTranscriptionController.preferredBluetoothDeviceId = settings.selectedBluetoothMicId.value

        if (source == MicLoopbackController.AudioSource.MIXED && g1 == null) {
            liveTranscriptionController.glassesMicFlow = null
            liveTranscriptionController.startListening()
            return
        }

        if (source == MicLoopbackController.AudioSource.GLASSES ||
            source == MicLoopbackController.AudioSource.MIXED
        ) {
            if (g1 == null) {
                _errorMessage.value = "Failed to start: Glasses not connected."
                return
            }

            g1AudioJob?.cancel()
            g1AudioJob = viewModelScope.launch {
                try {
                    g1.setMicrophoneHeadLift(true)

                    if (settings.streamToGlasses.value) {
                        repository.displayManager.startNativeTranscribeMode()
                    }
                    g1.setMicEnabled(true)

                    liveTranscriptionController.glassesMicFlow = g1.micData

                    if (source == MicLoopbackController.AudioSource.MIXED) {
                        liveTranscriptionController.startListening()
                        repository.displayManager.setMicListening(true)
                        return@launch
                    }

                    val firstPacket = withTimeoutOrNull(1500) {
                        g1.micData.first()
                    }

                    if (firstPacket == null) {
                        Log.e("LiveTranscriptionVM", "Glasses microphone failed to emit initial packets.")
                        if (source == MicLoopbackController.AudioSource.MIXED) {
                            liveTranscriptionController.glassesMicFlow = null
                            liveTranscriptionController.startListening()
                            return@launch
                        }
                        _errorMessage.value = "Transcription failed: No audio received from glasses."
                        g1.setMicEnabled(false)
                        repository.displayManager.stopNativeMode()
                        return@launch
                    }

                    repository.displayManager.setMicListening(true)
                    liveTranscriptionController.startListening()
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    Log.e("LiveTranscriptionVM", "Error starting transcription", e)
                    _errorMessage.value = "Error starting transcription: ${e.localizedMessage ?: "Unknown error"}"
                    g1.setMicEnabled(false)
                    repository.displayManager.stopNativeMode()
                }
            }
        } else {
            if (settings.streamToGlasses.value) {
                g1AudioJob?.cancel()
                g1AudioJob = viewModelScope.launch {
                    repository.displayManager.startNativeTranscribeMode()
                }
            }
            liveTranscriptionController.startListening()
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
        if (source == MicLoopbackController.AudioSource.GLASSES ||
            source == MicLoopbackController.AudioSource.MIXED
        ) {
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
        _transcribedPhrases.value = emptyList()
        repository.displayManager.clear()
        repository.displayManager.setMicListening(false)
    }

    override fun onCleared() {
        super.onCleared()
        liveTranscriptionController.release()
        cloudWhisperTranscriber.release()
        nativeSpeechTranscriber.release()
        languageIdentifier.close()
    }
}

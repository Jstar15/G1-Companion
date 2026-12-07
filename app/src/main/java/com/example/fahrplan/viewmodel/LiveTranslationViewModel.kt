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

    private val translationEngine = TranslationEngine(
        apiKey = settings.apiKey.value,
        scope = viewModelScope,
        context = application,
        mlKitManager = settings.mlKitTranslationManager
    )
    val liveTranscriptionController = LiveTranscriptionController(application, viewModelScope, activeTranscriber)

    val whisperError = activeTranscriberFlow.flatMapLatest { it.error }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val translationError = translationEngine.apiError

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
    private val sentToGlassesIds = mutableSetOf<Long>()
    private val sentCorrectedIds = mutableSetOf<Long>()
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

                    val speakerTag = liveTranscriptionController.consumePendingSpeakerTag()
                    translationEngine.queueTranslation(chunk, sourceLang, targetLang, speakerTag != null, speakerTag)
                    activeTranscriber.updateLiveText(remainder)
                }
                .addOnFailureListener {
                    val speakerTag = liveTranscriptionController.consumePendingSpeakerTag()
                    translationEngine.queueTranslation(chunk, sourceLang, targetLang, speakerTag != null, speakerTag)
                    activeTranscriber.updateLiveText(remainder)
                }
        },
        onDropChunk = { remainder ->
            activeTranscriber.updateLiveText(remainder)
        }
    )

    init {
        settings.isAutoAdaptiveAudioEnabled
            .onEach { liveTranscriptionController.autoAdaptiveAudioEnabled = it }
            .launchIn(viewModelScope)
        settings.isNeuralAdaptiveAudioEnabled
            .onEach { liveTranscriptionController.neuralAdaptiveAudioEnabled = it }
            .launchIn(viewModelScope)
        settings.developerMode
            .onEach { liveTranscriptionController.telemetryEnabled = it }
            .launchIn(viewModelScope)
        settings.isSpeakerChangeDetectionEnabled
            .onEach { liveTranscriptionController.speakerChangeDetectionEnabled = it }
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
                if (key.isNotBlank()) {
                    translationEngine.clearError()
                    _errorMessage.value = null
                }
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

        var lastWhisperModel: String? = null
        settings.whisperModel
            .onEach { model ->
                val changed = lastWhisperModel != null && lastWhisperModel != model
                lastWhisperModel = model
                val engine = resolveTranscriber(model)
                engine.model = model
                liveTranscriptionController.transcriber = engine
                if (changed) {
                    clearLiveTranscription()
                }
            }
            .launchIn(viewModelScope)

        var lastTranslateModel: String? = null
        settings.translateModel
            .onEach { model ->
                val changed = lastTranslateModel != null && lastTranslateModel != model
                lastTranslateModel = model
                translationEngine.model = model
                if (changed) {
                    clearLiveTranscription()
                }
            }
            .launchIn(viewModelScope)

        combine(
            settings.translateModel,
            settings.sourceLanguage,
            settings.targetLanguage,
            settings.downloadedMlKitLanguages
        ) { model, src, tgt, _ ->
            Triple(model, src, tgt)
        }.onEach { (model, src, tgt) ->
            if (TranslationEngine.isGoogleOfflineModel(model)) {
                val packError = translationEngine.checkGoogleOfflineReadiness(src, tgt)
                if (packError != null) {
                    _errorMessage.value = packError
                } else if (_errorMessage.value?.contains("language pack", ignoreCase = true) == true ||
                    _errorMessage.value?.contains("Google Offline", ignoreCase = true) == true
                ) {
                    _errorMessage.value = null
                    translationEngine.clearError()
                }
            } else if (_errorMessage.value?.contains("language pack", ignoreCase = true) == true ||
                _errorMessage.value?.contains("Google Offline", ignoreCase = true) == true
            ) {
                _errorMessage.value = null
                translationEngine.clearError()
            }
        }.launchIn(viewModelScope)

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
                    // Deliver EVERY completed phrase in order — never skip an earlier slow translation
                    // just because a newer phrase was appended to the end of the list.
                    for (phrase in phrases) {
                        if (phrase.translatedText != "Translating..." && phrase.id !in sentToGlassesIds) {
                            repository.displayManager.updateTranslateResult(
                                phrase.translatedText,
                                isSpeakerChange = phrase.isSpeakerChange,
                                speakerTag = phrase.speakerTag
                            )
                            sentToGlassesIds.add(phrase.id)
                        }
                        if (phrase.translatedText.endsWith("(corrected)") && phrase.id !in sentCorrectedIds) {
                            repository.displayManager.updateTranslateResult(phrase.translatedText)
                            sentCorrectedIds.add(phrase.id)
                        }
                    }
                }
            }.launchIn(viewModelScope)
    }

    fun startLiveTranscription() {
        translationEngine.clearError()
        _errorMessage.value = null

        val currentTranslateModel = settings.translateModel.value
        val needsCloudKey = !TranslationEngine.isOfflineModel(currentTranslateModel) ||
            !settings.whisperModel.value.startsWith("Native", ignoreCase = true)
        if (needsCloudKey && settings.apiKey.value.isBlank()) {
            _errorMessage.value = "OpenAI API key is missing. Open Settings to add your API key."
            return
        }

        if (TranslationEngine.isGoogleOfflineModel(currentTranslateModel)) {
            val src = settings.sourceLanguage.value
            val tgt = settings.targetLanguage.value
            val unsupported = com.example.fahrplan.translator.MlKitLanguageMapper.findUnsupportedLanguages(src, tgt)
            if (unsupported.isNotEmpty()) {
                _errorMessage.value = com.example.fahrplan.translator.MlKitLanguageMapper.formatUnsupportedError(unsupported)
                return
            }
            val missing = com.example.fahrplan.translator.MlKitLanguageMapper.findMissingDownloadedPacks(
                src,
                tgt,
                settings.downloadedMlKitLanguages.value
            )
            if (missing.isNotEmpty()) {
                _errorMessage.value = com.example.fahrplan.translator.MlKitLanguageMapper.formatMissingPacksError(missing)
                return
            }
        }

        stabilizer.clear()
        // Mark any existing phrases already on screen as delivered so restarting never replays old history to G1
        sentToGlassesIds.clear()
        sentCorrectedIds.clear()
        for (phrase in translationEngine.translatedPhrases.value) {
            if (phrase.translatedText != "Translating...") sentToGlassesIds.add(phrase.id)
            if (phrase.translatedText.endsWith("(corrected)")) sentCorrectedIds.add(phrase.id)
        }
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
        translationEngine.clearError()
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
        sentToGlassesIds.clear()
        sentCorrectedIds.clear()
        cloudWhisperTranscriber.clearLive()
        nativeSpeechTranscriber.clearLive()
        zipformerThaiTranscriber.clearLive()
        zipformerEnglishTranscriber.clearLive()
        liveTranscriptionController.resetSessionSpeakers()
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

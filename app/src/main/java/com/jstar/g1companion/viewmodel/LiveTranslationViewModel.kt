package com.jstar.g1companion.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jstar.g1companion.service.LiveTranscriptionController
import com.jstar.g1companion.service.MicLoopbackController
import com.jstar.g1companion.core.G1Event
import com.jstar.g1companion.transcribe.CloudWhisperTranscriber
import com.jstar.g1companion.transcribe.NativeSpeechTranscriber
import com.jstar.g1companion.transcribe.TranscriberEngine
import com.jstar.g1companion.transcribe.TranscriberRegistry
import com.jstar.g1companion.translator.TranslatedPhrase
import com.jstar.g1companion.translator.TranslationEngine
import com.jstar.g1companion.translator.TranslationProvider
import com.jstar.g1companion.translator.OpenAiErrorMessages
import com.jstar.g1companion.repository.G1Repository
import com.jstar.g1companion.utils.TranscriptProcessor
import com.jstar.g1companion.utils.TtsManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalCoroutinesApi::class)
class LiveTranslationViewModel(
    application: Application,
    private val repository: G1Repository,
    private val settings: SettingsViewModel
) : AndroidViewModel(application) {

    private val transcriberRegistry = TranscriberRegistry(viewModelScope, application, settings.apiKey.value)
    private val cloudWhisperTranscriber = transcriberRegistry.cloudWhisper
    private val nativeSpeechTranscriber = transcriberRegistry.nativeSpeech

    private fun resolveTranscriber(model: String): TranscriberEngine =
        transcriberRegistry.resolveTranscriber(model)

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
    private val sentToGlassesIds = mutableSetOf<Long>()
    private val sentCorrectedIds = mutableSetOf<Long>()

    private val languageIdentifier = LanguageIdentification.getClient()

    private fun dispatchValidChunk(chunk: String, sourceLang: String, targetLang: String) {
        val trimmedChunk = chunk.trim()
        if (trimmedChunk.isEmpty()) return

        val expectedBase = sourceLang.lowercase().take(2)
        if (expectedBase == "en") {
            translationEngine.queueTranslation(trimmedChunk, sourceLang, targetLang)
            return
        }

        languageIdentifier.identifyLanguage(trimmedChunk)
            .addOnSuccessListener { languageCode ->
                val detected = languageCode.lowercase()
                if (detected != "und" && detected == "en") {
                    Log.d("LiveTranslationVM", "ML Kit blocked English hallucination. Expected $sourceLang. Text: '$trimmedChunk'")
                    return@addOnSuccessListener
                }
                translationEngine.queueTranslation(trimmedChunk, sourceLang, targetLang)
            }
            .addOnFailureListener {
                translationEngine.queueTranslation(trimmedChunk, sourceLang, targetLang)
            }
    }

    private val stabilizer = TranscriptProcessor.createStabilizer(
        sourceLangSupplier = { settings.sourceLanguage.value },
        onValidChunk = { chunk, remainder ->
            // Update committedPrefix synchronously before async ML Kit check so incoming SODA partials never re-emit `chunk`.
            activeTranscriber.updateLiveText(remainder)
            dispatchValidChunk(chunk, settings.sourceLanguage.value, settings.targetLanguage.value)
        },
        onDropChunk = { remainder ->
            activeTranscriber.updateLiveText(remainder)
        }
    )

    init {
        nativeSpeechTranscriber.onFinalPhrase = { finalized ->
            val clean = finalized.trim()
            val sourceLang = settings.sourceLanguage.value
            val targetLang = settings.targetLanguage.value
            stabilizer.clear()
            if (clean.isNotEmpty() &&
                TranscriptProcessor.isExpectedLanguage(clean, sourceLang) &&
                !TranscriptProcessor.isGibberish(clean)
            ) {
                dispatchValidChunk(clean, sourceLang, targetLang)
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
        settings.isSpeakerChangeDetectionEnabled
            .onEach { translationEngine.isSpeakerChangeEnabled = it }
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

        // DeepSeek keeps its own key; the engine picks the right one from the model name.
        settings.deepSeekApiKey
            .onEach { key ->
                translationEngine.deepSeekApiKey = key
                if (key.isNotBlank() && TranslationProvider.isDeepSeekModel(settings.translateModel.value)) {
                    translationEngine.clearError()
                    _errorMessage.value = null
                }
            }
            .launchIn(viewModelScope)

        liveTranscriptionController.bindAudioSettings(
            settings,
            transcriberRegistry,
            viewModelScope
        ) {
            if (liveTranscriptionController.isListening.value) {
                stopLiveTranscription()
                startLiveTranscription()
            }
        }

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
                    // Deliver EVERY completed phrase in order ÃƒÂ¢Ã¢â€šÂ¬Ã¢â‚¬Â never skip an earlier slow translation
                    // just because a newer phrase was appended to the end of the list.
                    for (phrase in phrases) {
                        if (settings.hudShowOriginal.value) {
                            repository.displayManager.updateTranslateOriginal(phrase.originalText)
                        }
                        if (phrase.isFinal && phrase.translatedText != "Translating..." && phrase.id !in sentToGlassesIds) {
                            repository.displayManager.updateTranslateResult(
                                phrase.translatedText,
                                isSpeakerChange = phrase.isSpeakerChange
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

    /**
     * Immediate, user-visible "starting" state.
     *
     * Arming the glasses takes 1-3 s (head-lift, translate-mode handshake, mic enable, first-packet
     * handshake). Without this the button looked dead until the service reported `isListening`, and
     * a second tap started a second overlapping handshake.
     */
    private val _isStarting = MutableStateFlow(false)
    val isStarting = _isStarting.asStateFlow()

    fun startLiveTranscription() {
        if (_isStarting.value || liveTranscriptionController.isListening.value) return
        _isStarting.value = true
        viewModelScope.launch {
            try {
                beginLiveTranscription()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("LiveTranslationVM", "Error starting transcription", e)
                _errorMessage.value = "Error starting transcription: ${e.localizedMessage ?: "Unknown error"}"
            } finally {
                _isStarting.value = false
            }
        }
    }

    private suspend fun beginLiveTranscription() {
        translationEngine.clearError()
        _errorMessage.value = null

        val currentTranslateModel = settings.translateModel.value
        val whisperModel = settings.whisperModel.value
        val asrRunsOnDevice = whisperModel.startsWith("Native", ignoreCase = true) ||
            com.jstar.g1companion.download.ZipformerModelSpec.findByModelName(whisperModel) != null
        // A key is only needed when translation or ASR actually leaves the device, and each provider
        // has its own key: a DeepSeek model must not be blocked on (or satisfied by) the OpenAI key.
        val provider = TranslationProvider.forModel(currentTranslateModel)
        val translationLeavesDevice = !TranslationEngine.isOfflineModel(currentTranslateModel)
        val providerKey = if (provider == TranslationProvider.DEEPSEEK) {
            settings.deepSeekApiKey.value
        } else {
            settings.apiKey.value
        }
        if ((translationLeavesDevice || !asrRunsOnDevice) && translationLeavesDevice &&
            providerKey.isBlank()
        ) {
            _errorMessage.value = OpenAiErrorMessages.missingKey(provider)
            return
        }
        if (!asrRunsOnDevice && settings.apiKey.value.isBlank()) {
            // Cloud Whisper is always OpenAI, even when translation runs on DeepSeek/offline.
            _errorMessage.value = OpenAiErrorMessages.missingKey(TranslationProvider.OPENAI)
            return
        }

        // Offline models have to exist before the microphone opens: without this the screen showed
        // "Listening" while the ASR/translation engine could never produce anything.
        com.jstar.g1companion.download.ModelReadinessMessage
            .asrMessage(getApplication(), whisperModel)?.let { message ->
                _errorMessage.value = message
                return
            }
        com.jstar.g1companion.download.ModelReadinessMessage
            .translationMessage(getApplication(), currentTranslateModel)?.let { message ->
                _errorMessage.value = message
                return
            }

        if (TranslationEngine.isGoogleOfflineModel(currentTranslateModel)) {
            val src = settings.sourceLanguage.value
            val tgt = settings.targetLanguage.value
            val unsupported = com.jstar.g1companion.translator.MlKitLanguageMapper.findUnsupportedLanguages(src, tgt)
            if (unsupported.isNotEmpty()) {
                _errorMessage.value = com.jstar.g1companion.translator.MlKitLanguageMapper.formatUnsupportedError(unsupported)
                return
            }
            val missing = com.jstar.g1companion.translator.MlKitLanguageMapper.findMissingDownloadedPacks(
                src,
                tgt,
                settings.downloadedMlKitLanguages.value
            )
            if (missing.isNotEmpty()) {
                _errorMessage.value = com.jstar.g1companion.translator.MlKitLanguageMapper.formatMissingPacksError(missing)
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

                    val sourceLang = settings.sourceLanguage.value
                    val targetLang = settings.targetLanguage.value
                    if (settings.streamToGlasses.value) {
                        repository.displayManager.startNativeTranslateMode(sourceLang, targetLang)
                    }
                    g1.setMicEnabled(true)

                    liveTranscriptionController.glassesMicFlow = g1.micData

                    if (source == MicLoopbackController.AudioSource.MIXED) {
                        // Start the primary mic immediately. The G1 stream joins when packets arrive;
                        // a far/absent glasses mic must not block the available phone/BT stream.
                        liveTranscriptionController.startListening()
                        repository.displayManager.setMicListening(true)
                        return@launch
                    }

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
            // Wait for the handshake so the button shows "Starting..." for the real duration.
            g1AudioJob?.join()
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
        sentToGlassesIds.clear()
        sentCorrectedIds.clear()
        transcriberRegistry.clearAllLive()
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
        // Releases all four engines, including the two Zipformer models that used to leak.
        transcriberRegistry.releaseAll()
        translationEngine.release()
        languageIdentifier.close()
    }
}

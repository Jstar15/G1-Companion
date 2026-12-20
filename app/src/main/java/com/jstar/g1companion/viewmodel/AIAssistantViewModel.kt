package com.jstar.g1companion.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jstar.g1companion.service.LiveTranscriptionController
import com.jstar.g1companion.service.MicLoopbackController
import com.jstar.g1companion.core.G1Event
import com.jstar.g1companion.navigate.LocationToolService
import com.jstar.g1companion.navigate.PlaceResultFormatter
import com.jstar.g1companion.navigate.UserLocationDetails
import com.jstar.g1companion.repository.G1Repository
import com.jstar.g1companion.transcribe.AIToolCall
import com.jstar.g1companion.transcribe.RealtimeAIClient
import com.jstar.g1companion.transcribe.WebFactSearchService
import com.jstar.g1companion.transcribe.TranscriberRegistry
import com.jstar.g1companion.transcribe.TranscriberEngine
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class AIChatMessage(
    val id: Long = System.nanoTime(),
    val isUser: Boolean,
    val text: String
)

@OptIn(ExperimentalCoroutinesApi::class)
class AIAssistantViewModel(
    application: Application,
    private val repository: G1Repository,
    private val settings: SettingsViewModel
) : AndroidViewModel(application) {

    val aiModelOptions = listOf(
        LOCAL_LFM3_MODEL,
        FREE_CLOUD_MODEL,
        REALTIME_MODEL,
        com.jstar.g1companion.translator.TranslationEngine.MODEL_DEEPSEEK_CHAT
    )
    val isConnected = repository.isConnected

    companion object {
        const val FREE_CLOUD_MODEL = "Free Cloud AI (No Key)"
        const val FREE_CLOUD_ENDPOINT = "https://text.pollinations.ai/openai"
        const val FREE_CLOUD_REQUEST_MODEL = "openai"
        const val LOCAL_LFM3_MODEL = com.jstar.g1companion.assistant.Lfm3ChatProtocol.MODEL_NAME
        const val REALTIME_MODEL = "gpt-realtime-2.1-mini"
        /** Close-talk natural gain used when Companion AI's Adaptive DSP toggle is OFF. */
        const val CLOSE_TALK_AUDIO_GAIN = 3.0f
    }

    // Persisted: defaults to Local LFM2-1.2B Tool (Offline) so the assistant works out of the box
    // with zero rate limits, zero API keys, and fast pre-grounded live search.
    private val prefs = getApplication<Application>().getSharedPreferences("ui2_prefs", android.content.Context.MODE_PRIVATE)
    private val _selectedModel = MutableStateFlow(
        prefs.getString("assistant_model", LOCAL_LFM3_MODEL)
            ?.takeIf { it.isNotBlank() }
            ?.let { saved ->
                if (saved == com.jstar.g1companion.assistant.Lfm3ChatProtocol.LEGACY_LFM3_MODEL_NAME) {
                    prefs.edit().putString("assistant_model", LOCAL_LFM3_MODEL).apply()
                    LOCAL_LFM3_MODEL
                } else {
                    saved
                }
            }
            ?: LOCAL_LFM3_MODEL
    )
    val selectedModel = _selectedModel.asStateFlow()
    val teleprompterSpeed = settings.aiTeleprompterSpeed

    fun slowerTeleprompter() = settings.stepAiTeleprompterSpeed(-1)
    fun fasterTeleprompter() = settings.stepAiTeleprompterSpeed(+1)
    fun teleprompterSpeedShortLabel(speed: Float): String = settings.aiTeleprompterSpeedShortLabel(speed)

    private fun isFreeCloudModel(model: String): Boolean = model == FREE_CLOUD_MODEL
    private fun isLocalLfm3Model(model: String): Boolean = model == LOCAL_LFM3_MODEL

    /** True when the selected model runs the text chat pipeline instead of the realtime socket. */
    private fun isChatModel(model: String): Boolean =
        isFreeCloudModel(model) ||
            isLocalLfm3Model(model) ||
            com.jstar.g1companion.translator.TranslationProvider.isDeepSeekModel(model)

    private val aiClient = RealtimeAIClient(viewModelScope, settings.apiKey.value)
    private val locationToolService = LocationToolService(application)
    private val webFactSearchService = WebFactSearchService()
    @Volatile private var cachedLocationDetails: UserLocationDetails? = null
    val liveTranscriptionController = LiveTranscriptionController(application, viewModelScope, aiClient)

    // Chat mode (local LFM3-1.7B / deepseek-chat): speech is transcribed on device, then sent as text.
    private val transcriberRegistry = TranscriberRegistry(viewModelScope, getApplication(), settings.apiKey.value)
    private val lfmLlama by lazy { com.jstar.g1companion.assistant.LfmLlamaNative() }
    private var lfmInitialized = false
    private var chatTranscriber: TranscriberEngine? = null
    private var chatJob: Job? = null
    private var chatPartialJob: Job? = null
    private var utteranceCommitJob: Job? = null
    private val utteranceLock = Any()
    private val pendingUtteranceBuffer = StringBuilder()
    private var latestLivePartial: String = ""
    private var queuedUtterance: String? = null

    private val _messages = MutableStateFlow<List<AIChatMessage>>(emptyList())
    val messages = _messages.asStateFlow()

    private val _streamingResponse = MutableStateFlow("")
    val streamingResponse = _streamingResponse.asStateFlow()

    private val _statusText = MutableStateFlow("Double-tap Left TouchBar or tap Start")
    val statusText = _statusText.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage = _errorMessage.asStateFlow()

    private val _toolActions = MutableSharedFlow<AIToolCall>(extraBufferCapacity = 4)
    val toolActions: SharedFlow<AIToolCall> = _toolActions.asSharedFlow()

    // ---- assistant history -------------------------------------------------------------------
    //
    // Persistence moved here from G1AssistantRoute. The history screen is disposed as soon as the
    // user opens the chat route, so a session started (and listened to) from the chat route was
    // never written: chats vanished from the list. The ViewModel owns the transcript, so it owns
    // the history too.
    private val historyStore = com.jstar.g1companion.ui2.data.AssistantHistoryStore(application)

    private val _assistantHistory = MutableStateFlow(historyStore.all())
    val assistantHistory: StateFlow<List<com.jstar.g1companion.ui2.data.AssistantConversation>> =
        _assistantHistory.asStateFlow()

    /** Wall-clock start of the session being persisted, or 0 when no session is active. */
    private var historySessionStartMs = 0L

    private var g1AudioJob: Job? = null
    private val messageLock = Any()
    private var pendingUserMessageId: Long? = null
    private var activeTurnUserMessageId: Long? = null

    init {
        settings.apiKey.onEach { aiClient.apiKey = it }.launchIn(viewModelScope)
        // Companion AI is close-talk by default (DSP OFF) so it doesn't amplify background voices
        // across the room; users can opt into the full adaptive DSP pipeline in Companion AI settings.
        settings.vadSensitivity.onEach { sensitivity ->
            transcriberRegistry.cloudWhisper.vadSensitivity = sensitivity
            transcriberRegistry.nativeSpeech.vadSensitivity = sensitivity
            if (liveTranscriptionController.isListening.value && isChatModel(_selectedModel.value)) {
                stopSession()
                startSession()
            }
        }.launchIn(viewModelScope)
        settings.isCloudVadEnabled.onEach { enabled ->
            transcriberRegistry.cloudWhisper.isCloudVadEnabled = enabled
            transcriberRegistry.nativeSpeech.isCloudVadEnabled = enabled
        }.launchIn(viewModelScope)

        val refreshAudioConfig: (Any?) -> Unit = { applyAssistantAudioConfig() }
        settings.isAssistantDspEnabled.onEach(refreshAudioConfig).launchIn(viewModelScope)
        settings.audioGain.onEach(refreshAudioConfig).launchIn(viewModelScope)
        settings.isHighPassEnabled.onEach(refreshAudioConfig).launchIn(viewModelScope)
        settings.isRNNoiseEnabled.onEach(refreshAudioConfig).launchIn(viewModelScope)
        settings.isDeepFilterEnabled.onEach(refreshAudioConfig).launchIn(viewModelScope)
        settings.deepFilterStrength.onEach(refreshAudioConfig).launchIn(viewModelScope)
        settings.isHardwareNSEnabled.onEach(refreshAudioConfig).launchIn(viewModelScope)
        settings.isHardwareAGCEnabled.onEach(refreshAudioConfig).launchIn(viewModelScope)
        settings.isAdaptiveMicGainEnabled.onEach(refreshAudioConfig).launchIn(viewModelScope)
        settings.isAutoAdaptiveAudioEnabled.onEach(refreshAudioConfig).launchIn(viewModelScope)
        settings.isNeuralAdaptiveAudioEnabled.onEach(refreshAudioConfig).launchIn(viewModelScope)
        settings.developerMode.onEach { liveTranscriptionController.telemetryEnabled = it }.launchIn(viewModelScope)
        applyAssistantAudioConfig()

        aiClient.error.onEach { err ->
            if (err != null) {
                val friendly = friendlyError(err)
                _errorMessage.value = friendly
                // A dead key/credits is not a transient connection blip: stop the session instead of
                // leaving a fake "Listening" state with a live-looking Stop button.
                if (err.contains("credits", ignoreCase = true) ||
                    err.contains("invalid", ignoreCase = true) ||
                    err.contains("401") ||
                    err.contains("missing", ignoreCase = true)
                ) {
                    stopSession()
                    runCatching { aiClient.stop() }
                    _errorMessage.value = friendly
                    _statusText.value = "Companion AI unavailable"
                    // The glasses were left on the AI HUD, so they kept showing "Listening" while the
                    // phone had already given up. Print the reason there, then leave AI mode.
                    runCatching {
                        repository.displayManager.streamAIResponse(friendly, isFinal = true)
                        repository.displayManager.stopNativeMode()
                    }
                }
            }
        }.launchIn(viewModelScope)

        aiClient.isConnected.onEach { connected ->
            if (connected) _errorMessage.value = null
        }.launchIn(viewModelScope)

        // Save the conversation whenever a live session ends, wherever it was started from.
        liveTranscriptionController.isListening.onEach { listening ->
            if (listening) {
                if (historySessionStartMs == 0L) historySessionStartMs = System.currentTimeMillis()
            } else if (historySessionStartMs > 0L) {
                persistHistorySession()
            }
        }.launchIn(viewModelScope)

        aiClient.onUserSpeechStarted = {
            synchronized(messageLock) {
                if (pendingUserMessageId == null) {
                    val msg = AIChatMessage(isUser = true, text = "Listening...")
                    pendingUserMessageId = msg.id
                    _messages.value = _messages.value + msg
                }
            }
            _statusText.value = "Listening..."
            if (settings.streamToGlasses.value) {
                repository.displayManager.setAIListening()
            }
        }

        aiClient.onUserTranscript = { userText ->
            val aiAlreadyStarted: Boolean
            synchronized(messageLock) {
                aiAlreadyStarted = activeTurnUserMessageId != null
                val targetId = activeTurnUserMessageId ?: pendingUserMessageId
                if (targetId != null) {
                    _messages.value = _messages.value.map { msg ->
                        if (msg.id == targetId) msg.copy(text = userText) else msg
                    }
                    if (activeTurnUserMessageId == targetId) activeTurnUserMessageId = null
                    if (pendingUserMessageId == targetId) pendingUserMessageId = null
                } else {
                    _messages.value = _messages.value + AIChatMessage(isUser = true, text = userText)
                }
            }
            if (!aiAlreadyStarted) {
                _statusText.value = "Thinking..."
                if (settings.streamToGlasses.value) {
                    repository.displayManager.setAIThinking()
                }
            }
        }

        aiClient.onAIResponseStart = {
            synchronized(messageLock) {
                val userId = pendingUserMessageId ?: run {
                    val msg = AIChatMessage(isUser = true, text = "...")
                    _messages.value = _messages.value + msg
                    msg.id
                }
                activeTurnUserMessageId = userId
                pendingUserMessageId = null
            }
            _streamingResponse.value = ""
            _statusText.value = "Responding..."
            if (settings.streamToGlasses.value) {
                repository.displayManager.initAIDisplay()
            }
        }

        aiClient.onAIResponseDelta = { fullText ->
            _streamingResponse.value = fullText
            if (settings.streamToGlasses.value) {
                repository.displayManager.streamAIResponse(fullText, isFinal = false)
            }
        }

        aiClient.onAIResponseDone = { finalText ->
            _streamingResponse.value = ""
            synchronized(messageLock) {
                _messages.value = _messages.value + AIChatMessage(isUser = false, text = finalText)
            }
            _statusText.value = "Chat open â€” speak again or double-tap Right to close"
            if (settings.streamToGlasses.value) {
                repository.displayManager.streamAIResponse(finalText, isFinal = true)
            }
        }

        aiClient.onToolCall = { callId, toolCall ->
            viewModelScope.launch {
                val outputJson = executeToolCall(toolCall)
                // Navigation / screen-opening tools already answered the model with an ack inside
                // executeToolCall (triggerResponse=false); the data tools still need a turn.
                val needsTurn = toolCall is AIToolCall.SearchWeb || toolCall is AIToolCall.FindPlace
                aiClient.sendToolResult(callId, outputJson, triggerResponse = needsTurn)
            }
        }
    }

    /**
     * Runs one tool the model asked for and returns the JSON result handed back to it.
     *
     * Shared by the realtime socket and the DeepSeek chat pipeline so both can navigate, search and
     * launch screens with identical behaviour.
     */
    private suspend fun executeToolCall(toolCall: AIToolCall): String = when (toolCall) {
        is AIToolCall.SearchWeb -> {
            _statusText.value = "Searching web: ${toolCall.query}..."
            if (settings.streamToGlasses.value) {
                runCatching { repository.displayManager.setAIThinking() }
            }
            val output = runCatching {
                webFactSearchService.search(
                    query = toolCall.query,
                    location = cachedLocationDetails,
                    apiKey = settings.apiKey.value
                )
            }.getOrElse { error ->
                Log.e("AIAssistantVM", "search_web failed: ${error.message}", error)
                """{"error":"web search failed"}"""
            }
            Log.i("AIAssistantVM", "search_web('${toolCall.query}') completed")
            output
        }
        is AIToolCall.FindPlace -> {
            _statusText.value = "Searching web for ${toolCall.query} nearby..."
            runCatching {
                locationToolService.searchPlacesWithWeb(
                    query = toolCall.query,
                    travelMode = toolCall.mode,
                    apiKey = settings.apiKey.value
                )
            }.getOrElse { error ->
                Log.e("AIAssistantVM", "find_place failed: ${error.message}", error)
                """{"error":"place search failed"}"""
            }
        }
        is AIToolCall.StartNavigation -> {
            val summary = "Starting ${toolCall.mode} navigation to ${toolCall.destination}..."
            appendAssistantLine(summary)
            _statusText.value = summary
            _toolActions.tryEmit(toolCall)
            org.json.JSONObject()
                .put("status", "navigation_started")
                .put("destination", toolCall.destination)
                .put("mode", toolCall.mode)
                .toString()
        }
        is AIToolCall.OpenLiveTranslation -> {
            appendAssistantLine("Opening Live Translation...")
            _toolActions.tryEmit(toolCall)
            """{"status":"ok"}"""
        }
        is AIToolCall.OpenTranscribe -> {
            appendAssistantLine("Opening Live Transcribe...")
            _toolActions.tryEmit(toolCall)
            """{"status":"ok"}"""
        }
    }

    /**
     * Applies either clean close-talk capture (when Companion AI's Adaptive DSP toggle is OFF,
     * the default) or the global far-field adaptive DSP stack (when opted in).
     */
    private fun applyAssistantAudioConfig() {
        val dspOn = settings.isAssistantDspEnabled.value
        if (dspOn) {
            liveTranscriptionController.audioGain = settings.audioGain.value
            liveTranscriptionController.highPassEnabled = settings.isHighPassEnabled.value
            liveTranscriptionController.rnNoiseEnabled = settings.isRNNoiseEnabled.value
            liveTranscriptionController.deepFilterEnabled = settings.isDeepFilterEnabled.value
            liveTranscriptionController.deepFilterStrength = settings.deepFilterStrength.value
            liveTranscriptionController.hardwareNSEnabled = settings.isHardwareNSEnabled.value
            liveTranscriptionController.hardwareAGCEnabled = settings.isHardwareAGCEnabled.value
            liveTranscriptionController.adaptiveMicGainEnabled = settings.isAdaptiveMicGainEnabled.value
            liveTranscriptionController.autoAdaptiveAudioEnabled = settings.isAutoAdaptiveAudioEnabled.value
            liveTranscriptionController.neuralAdaptiveAudioEnabled = settings.isNeuralAdaptiveAudioEnabled.value
        } else {
            liveTranscriptionController.autoAdaptiveAudioEnabled = false
            liveTranscriptionController.neuralAdaptiveAudioEnabled = false
            liveTranscriptionController.adaptiveMicGainEnabled = false
            liveTranscriptionController.rnNoiseEnabled = false
            liveTranscriptionController.deepFilterEnabled = false
            liveTranscriptionController.highPassEnabled = true
            liveTranscriptionController.hardwareNSEnabled = true
            liveTranscriptionController.hardwareAGCEnabled = true
            liveTranscriptionController.audioGain = CLOSE_TALK_AUDIO_GAIN
        }
    }

    /** Adds a system-style line to the transcript and mirrors it to the glasses HUD. */
    private fun appendAssistantLine(text: String) {
        _streamingResponse.value = ""
        synchronized(messageLock) {
            _messages.value = _messages.value + AIChatMessage(isUser = false, text = text)
        }
        if (settings.streamToGlasses.value) {
            runCatching { repository.displayManager.streamAIResponse(text, isFinal = true) }
        }
    }

    fun setModel(model: String) {
        // Switching between the realtime session and the chat pipeline mid-session would leave the
        // controller pointed at the wrong transcriber, so end the current session first.
        if (model != _selectedModel.value && liveTranscriptionController.isListening.value) {
            stopSession()
        }
        _selectedModel.value = model
        prefs.edit().putString("assistant_model", model).apply()
        aiClient.model = model
    }

    private fun friendlyError(raw: String): String = when {
        raw.contains("credits", ignoreCase = true) ->
            "OpenAI credits are exhausted. Add credits in Settings \u2192 API Keys, or set AI Model to deepseek-chat in Companion AI settings (your DeepSeek key works)."
        // Narrow match: a bare `contains("invalid")` turned unrelated server messages (e.g.
        // "Invalid value for 'audio.format'") into a bogus "your API key is invalid" prompt.
        raw.contains("invalid_api_key", ignoreCase = true) ||
            raw.contains("invalid api key", ignoreCase = true) ||
            raw.contains("incorrect api key", ignoreCase = true) ||
            raw.contains("401") ->
            "OpenAI API key is invalid. Update it in Settings \u2192 API Keys."
        raw.contains("missing", ignoreCase = true) ->
            "OpenAI API key missing. Add it in Settings \u2192 API Keys."
        else -> raw
    }

    fun startSession() {
        if (liveTranscriptionController.isListening.value) return
        _errorMessage.value = null
        // deepseek-chat has no realtime audio API: run speech -> ASR -> chat -> spoken reply instead.
        if (isChatModel(_selectedModel.value)) {
            startChatSession()
            return
        }
        val key = settings.apiKey.value.trim()
        if (key.isEmpty() || key == "KEY_NOT_FOUND") {
            _errorMessage.value = "OpenAI API key missing. Add it in Settings \u2192 API Keys."
            _statusText.value = "API key required"
            return
        }
        val g1 = repository.connectedG1
        val source = settings.liveTranslationSource.value
        liveTranscriptionController.activeSource = source
        liveTranscriptionController.preferredBluetoothDeviceId = settings.selectedBluetoothMicId.value

        g1AudioJob?.cancel()
        g1AudioJob = viewModelScope.launch {
            try {
                // Inject current GPS + neighborhood/city context into Realtime AI instructions
                val locDetails = withTimeoutOrNull(800L) {
                    locationToolService.getCurrentLocationDetails()
                }
                cachedLocationDetails = locDetails
                aiClient.locationContext = locDetails?.let { d ->
                    val latStr = String.format(java.util.Locale.US, "%.5f", d.point.lat)
                    val lonStr = String.format(java.util.Locale.US, "%.5f", d.point.lon)
                    if (!d.fullAddress.isNullOrBlank()) {
                        "User's exact current location: ${d.fullAddress} (GPS $latStr, $lonStr)."
                    } else {
                        "User's current GPS coordinates: $latStr, $lonStr."
                    }
                }
                if (settings.streamToGlasses.value && g1 != null) {
                    repository.displayManager.startNativeAIMode()
                }
                if (source == MicLoopbackController.AudioSource.GLASSES) {
                    if (g1 == null) {
                        _errorMessage.value = "Glasses not connected."
                        return@launch
                    }
                    g1.setMicEnabled(true)
                    liveTranscriptionController.glassesMicFlow = g1.micData
                    val firstPacket = withTimeoutOrNull(1500) { g1.micData.first() }
                    if (firstPacket == null) {
                        _errorMessage.value = "No audio received from glasses mic."
                        g1.setMicEnabled(false)
                        repository.displayManager.stopNativeMode()
                        return@launch
                    }
                }
                applyAssistantAudioConfig()
                _statusText.value = "Listening — ask anything..."
                liveTranscriptionController.startListening()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e("AIAssistantVM", "Failed to start AI session", e)
                _errorMessage.value = e.localizedMessage ?: "Failed to start AI"
                g1?.setMicEnabled(false)
                repository.displayManager.stopNativeMode()
            }
        }
    }

    // ---------------------------------------------------------------- chat mode (deepseek-chat)

    /**
     * Starts a text-chat session: the microphone feeds the regular on-device/cloud recogniser, every
     * finished utterance becomes a chat turn, and the reply is spoken and shown.
     *
     * The realtime model listens continuously on its own socket; DeepSeek only offers request/response,
     * so this path reuses the same microphone plumbing with an ASR engine in front of it.
     */
    private fun startChatSession() {
        val localLfm = isLocalLfm3Model(_selectedModel.value)
        val freeCloud = isFreeCloudModel(_selectedModel.value)
        if (localLfm) {
            val missing = com.jstar.g1companion.download.ModelReadinessMessage.lfm3Message(getApplication())
            if (missing != null) {
                _errorMessage.value = missing
                _statusText.value = "Offline AI model not downloaded"
                return
            }
        } else if (!freeCloud) {
            val deepSeekKey = settings.deepSeekApiKey.value.trim()
            if (deepSeekKey.isEmpty()) {
                _errorMessage.value = com.jstar.g1companion.translator.OpenAiErrorMessages.missingKey(
                    com.jstar.g1companion.translator.TranslationProvider.DEEPSEEK
                )
                _statusText.value = "DeepSeek API key required"
                return
            }
        }
        val g1 = repository.connectedG1
        val source = settings.liveTranslationSource.value
        if (source == MicLoopbackController.AudioSource.GLASSES && g1 == null) {
            _errorMessage.value = "Glasses not connected."
            return
        }

        // Use the exact same speech recogniser the user runs in Live Transcribe (defaults to
        // Android Native Speech) so transcription quality, speed, and DSP match 1:1. A 1:1 offline
        // bundle decodes exactly one language, so any mismatch with assistantLanguage falls back to
        // Native Speech instead of silently transcribing into the wrong language.
        val language = settings.assistantLanguage.value
        val selectedSpeechModel = settings.whisperModel.value
        val lockedLanguage = SettingsViewModel.lockedSourceLanguageForModel(selectedSpeechModel)
        val modelToUse =
            if (lockedLanguage != null && !language.startsWith(lockedLanguage)) "Native (Android)"
            else selectedSpeechModel
        val transcriber = transcriberRegistry.resolveTranscriber(modelToUse).apply {
            model = modelToUse
            apiKey = settings.apiKey.value
            sourceLanguage = language
            onFinalPhrase = { rawText ->
                onChatSpeechFinal(rawText)
            }
        }
        chatTranscriber = transcriber

        // Stream live partial words into the user bubble and defer utterance commit whenever the
        // user keeps talking, so natural mid-sentence pauses never cut them off.
        chatPartialJob?.cancel()
        chatPartialJob = transcriber.partialTranscript
            .onEach { partial -> onChatSpeechPartial(partial) }
            .launchIn(viewModelScope)

        // Pre-warm the local LFM2 GGUF model on big/mid cores (nice +1 keeps foreground cpuset
        // while yielding to THREAD_PRIORITY_AUDIO -16).
        if (localLfm) {
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                withLlmPriority {
                    val modelFile = java.io.File(
                        getApplication<Application>().filesDir,
                        com.jstar.g1companion.assistant.Lfm3ChatProtocol.MODEL_FILE_NAME
                    )
                    lfmInitialized = true
                    if (!lfmLlama.isLoaded(modelFile.absolutePath)) {
                        lfmLlama.load(modelFile.absolutePath, nCtx = 2048, nThreads = 4)
                    }
                }
            }
        }
        // Swap the realtime socket for the recogniser; the controller owns the mic session.
        liveTranscriptionController.transcriber = transcriber
        resetChatHistory()

        liveTranscriptionController.activeSource = source
        liveTranscriptionController.preferredBluetoothDeviceId = settings.selectedBluetoothMicId.value

        g1AudioJob?.cancel()
        g1AudioJob = viewModelScope.launch {
            try {
                if (settings.streamToGlasses.value && g1 != null) {
                    repository.displayManager.startNativeAIMode()
                }
                if (source == MicLoopbackController.AudioSource.GLASSES) {
                    g1 ?: run {
                        _errorMessage.value = "Glasses not connected."
                        return@launch
                    }
                    g1.setMicEnabled(true)
                    liveTranscriptionController.glassesMicFlow = g1.micData
                    val firstPacket = withTimeoutOrNull(1500) { g1.micData.first() }
                    if (firstPacket == null) {
                        _errorMessage.value = "No audio received from glasses mic."
                        g1.setMicEnabled(false)
                        repository.displayManager.stopNativeMode()
                        return@launch
                    }
                }
                applyAssistantAudioConfig()
                _statusText.value = "Listening \u2014 ask anything..."
                liveTranscriptionController.startListening()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e("AIAssistantVM", "Failed to start chat session", e)
                _errorMessage.value = e.localizedMessage ?: "Failed to start AI"
                g1?.setMicEnabled(false)
                repository.displayManager.stopNativeMode()
            }
        }
    }

    /** Debug/automation entry point: ask a question as if it had been spoken. */
    fun askText(text: String) {
        if (!com.jstar.g1companion.BuildConfig.DEBUG) return
        dispatchChatUtterance(text)
    }

    private fun dispatchChatUtterance(text: String) {
        val model = _selectedModel.value
        when {
            isLocalLfm3Model(model) -> askLocalLfm3(text)
            isFreeCloudModel(model) -> askCloudChat(text, freeCloud = true)
            else -> askCloudChat(text, freeCloud = false)
        }
    }

    /**
     * Runs one utterance through the local Liquid AI **LFM3-1.7B (Q4_K_M)** GGUF model via
     * `llama.cpp`, supporting up to 3 rounds of tool calling (`search_web`, `find_place`, etc.)
     * using the existing [AIToolRegistry] and key-free Brave search.
     */
    private fun askLocalLfm3(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val missing = com.jstar.g1companion.download.ModelReadinessMessage.lfm3Message(getApplication())
        if (missing != null) {
            _errorMessage.value = missing
            return
        }
        val history = synchronized(messageLock) {
            val turns = _messages.value
                .filterNot { it.id == pendingUserMessageId }
                .takeLast(com.jstar.g1companion.assistant.Lfm3ChatProtocol.MAX_HISTORY_TURNS)
            finalizePendingUserBubbleLocked(trimmed)
            turns.map {
                com.jstar.g1companion.assistant.Lfm3ChatProtocol.Turn(
                    role = if (it.isUser) "user" else "assistant",
                    content = it.text
                )
            }
        }
        _errorMessage.value = null
        _streamingResponse.value = "Thinking\u2026"
        _statusText.value = "Thinking locally (LFM2-1.2B)..."
        if (settings.streamToGlasses.value) {
            runCatching {
                repository.displayManager.initAIDisplay()
                repository.displayManager.streamAIResponse(trimmed, isFinal = false)
            }
        }

        if (lfmInitialized) lfmLlama.abort()
        chatJob?.cancel()
        chatJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val modelFile = java.io.File(
                    getApplication<Application>().filesDir,
                    com.jstar.g1companion.assistant.Lfm3ChatProtocol.MODEL_FILE_NAME
                )
                lfmInitialized = true
                if (!lfmLlama.isLoaded(modelFile.absolutePath)) {
                    _statusText.value = "Loading LFM2-1.2B..."
                    val loaded = withLlmPriority {
                        lfmLlama.load(modelFile.absolutePath, nCtx = 2048, nThreads = 4)
                    }
                    if (!loaded) {
                        _errorMessage.value = "Failed to load LFM2-1.2B model. Try re-downloading in Settings \u2192 Speech Models."
                        return@launch
                    }
                }

                // Fast 1-pass pre-grounding for live queries (standings, weather, scores, news):
                // fetches live data first and skips the ~350-token tool schema, cutting latency ~3-4x.
                var preGrounded = false
                val effectiveUserTurn = if (com.jstar.g1companion.transcribe.WebFactSearchProtocol.looksLikeLiveQuery(trimmed)) {
                    _statusText.value = "Checking live web..."
                    val toolJson = executeToolCall(com.jstar.g1companion.transcribe.AIToolCall.SearchWeb(trimmed))
                    val liveAnswer = runCatching {
                        org.json.JSONObject(toolJson).optString("answer", "").trim().ifBlank { null }
                    }.getOrNull()
                    if (liveAnswer != null) {
                        preGrounded = true
                        "$trimmed\n\nLive data: $liveAnswer"
                    } else {
                        trimmed
                    }
                } else {
                    trimmed
                }

                val turns = history.toMutableList()
                turns.add(com.jstar.g1companion.assistant.Lfm3ChatProtocol.Turn("user", effectiveUserTurn))

                var finalReply: String? = null
                var rounds = 0
                var pendingToolResults: List<String> = emptyList()
                val maxRounds = if (preGrounded) 1 else 3
                while (rounds < maxRounds && finalReply == null) {
                    rounds++
                    _statusText.value = if (rounds == 1) "Thinking locally..." else "Reading search results..."
                    val isFirstRound = (rounds == 1)
                    val prompt = if (isFirstRound) {
                        com.jstar.g1companion.assistant.Lfm3ChatProtocol.buildPrompt(
                            turns = turns,
                            includeTools = !preGrounded
                        )
                    } else {
                        com.jstar.g1companion.assistant.Lfm3ChatProtocol.buildToolContinuationSuffix(pendingToolResults)
                    }
                    val roundBuffer = StringBuilder()
                    var lastStreamedVisible = ""

                    val raw = withLlmPriority {
                        lfmLlama.generate(
                            prompt = prompt,
                            clearMemory = isFirstRound
                        ) { piece ->
                            roundBuffer.append(piece)
                            val visible = com.jstar.g1companion.assistant.Lfm3ChatProtocol
                                .stripHiddenBlocks(roundBuffer.toString())
                            if (visible.isNotEmpty() && visible != lastStreamedVisible) {
                                lastStreamedVisible = visible
                                _streamingResponse.value = visible
                                if (settings.streamToGlasses.value) {
                                    runCatching {
                                        repository.displayManager.streamAIResponse(visible, isFinal = false)
                                    }
                                }
                            }
                            true
                        }
                    }

                    val parsed = com.jstar.g1companion.assistant.Lfm3ChatProtocol.parseResponse(raw)
                    if (com.jstar.g1companion.BuildConfig.DEBUG) {
                        Log.i("AIAssistantVM", "LFM2 round=$rounds calls=${parsed.toolCalls.size} raw=$raw")
                    }
                    if (parsed.toolCalls.isEmpty()) {
                        finalReply = parsed.visibleText.ifBlank { null }
                        if (finalReply == null) _errorMessage.value = "LFM2-1.2B returned an empty answer."
                        break
                    }

                    turns.add(com.jstar.g1companion.assistant.Lfm3ChatProtocol.Turn("assistant", raw.trim()))
                    val roundResults = mutableListOf<String>()
                    for (call in parsed.toolCalls) {
                        _statusText.value = if (call.name == com.jstar.g1companion.transcribe.AIToolRegistry.TOOL_SEARCH_WEB) {
                            "Searching the web..."
                        } else {
                            "Running ${call.name}..."
                        }
                        val typed = com.jstar.g1companion.transcribe.AIToolRegistry.parseToolCall(call.name, call.argumentsJson)
                        val result = if (typed != null) {
                            try {
                                executeToolCall(typed)
                            } catch (error: Exception) {
                                if (error is kotlinx.coroutines.CancellationException) throw error
                                Log.e("AIAssistantVM", "LFM2 tool ${call.name} failed", error)
                                """{"error":"tool failed"}"""
                            }
                        } else {
                            """{"error":"unsupported tool"}"""
                        }
                        turns.add(com.jstar.g1companion.assistant.Lfm3ChatProtocol.Turn("tool", result))
                        roundResults.add(result)
                    }
                    pendingToolResults = roundResults
                }

                if (finalReply != null) {
                    synchronized(messageLock) {
                        _messages.value = _messages.value + AIChatMessage(isUser = false, text = finalReply)
                    }
                    if (settings.streamToGlasses.value) {
                        // Finish cleanly on the already-running teleprompter roller instead of
                        // cancelling and re-initing initEvenAIDisplay() mid-packet (which desynced L/R eyes).
                        runCatching { repository.displayManager.streamAIResponse(finalReply, isFinal = true) }
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e("AIAssistantVM", "Local LFM3 generation failed", e)
                _errorMessage.value = e.localizedMessage ?: "Local LFM3 error"
            } finally {
                _streamingResponse.value = ""
                _statusText.value = if (liveTranscriptionController.isListening.value) {
                    "Listening \u2014 ask anything..."
                } else {
                    "Double-tap Left TouchBar or tap Start"
                }
                dispatchNextQueuedUtterance()
            }
        }
    }

    /**
     * Runs [block] at `nice +1` (stays in Android's fast foreground big/mid-core cpuset instead
     * of being pinned to slow A55 little cores by `THREAD_PRIORITY_BACKGROUND`, while still
     * yielding to `THREAD_PRIORITY_AUDIO` at `-16`).
     */
    private inline fun <T> withLlmPriority(block: () -> T): T {
        val tid = android.os.Process.myTid()
        val prev = runCatching { android.os.Process.getThreadPriority(tid) }.getOrNull()
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_LESS_FAVORABLE) }
        return try {
            block()
        } finally {
            if (prev != null) {
                runCatching { android.os.Process.setThreadPriority(prev) }
            }
        }
    }

    /**
     * Live partial speech from the active chat transcriber.
     *
     * NativeSpeechTranscriber runs in continuous 30 s dictation mode and delivers live speech
     * through `partialTranscript` rather than firing `onFinalPhrase` after every sentence.
     * Updating the live bubble AND resetting a 1.2 s pause timer on every partial update gives
     * natural conversational turn-taking: you are never cut off while speaking, and 1.2 s after
     * you finish your sentence it commits cleanly via `updateLiveText("")` with zero 30 s wait.
     */
    private fun onChatSpeechPartial(partial: String) {
        val cleanPartial = partial.trim()
        if (cleanPartial.isEmpty()) return
        val preview = synchronized(utteranceLock) {
            latestLivePartial = cleanPartial
            val buffered = pendingUtteranceBuffer.toString().trim()
            if (buffered.isEmpty()) cleanPartial else "$buffered $cleanPartial"
        }
        upsertPendingUserBubble(preview)
        if (chatJob?.isActive != true) {
            _statusText.value = "Listening..."
        }
        // 2.2 s natural pause lets the user breathe between clauses without splitting sentences.
        scheduleUtteranceCommit(2200L)
    }

    /** Finalized speech fragment: stitch across brief natural pauses before dispatching to the AI. */
    private fun onChatSpeechFinal(rawText: String) {
        val clean = rawText.trim()
        if (clean.isEmpty() || com.jstar.g1companion.utils.TranscriptProcessor.isGibberish(clean)) return
        val combined = synchronized(utteranceLock) {
            latestLivePartial = ""
            if (pendingUtteranceBuffer.isNotEmpty()) pendingUtteranceBuffer.append(' ')
            pendingUtteranceBuffer.append(clean)
            pendingUtteranceBuffer.toString().trim()
        }
        upsertPendingUserBubble(combined)
        scheduleUtteranceCommit(2200L)
    }

    private fun isLikelyStrayFragment(text: String): Boolean {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size >= 2) return false
        val w = words.firstOrNull()?.lowercase(java.util.Locale.US)?.trim('.', ',', '?', '!') ?: return true
        val allowedSingleWords = setOf(
            "yes", "no", "yeah", "nope", "thanks", "thank", "stop", "repeat",
            "why", "more", "hello", "hi", "hey", "ok", "okay", "sure", "continue"
        )
        return w !in allowedSingleWords && w.length < 10
    }

    private fun scheduleUtteranceCommit(delayMs: Long) {
        utteranceCommitJob?.cancel()
        utteranceCommitJob = viewModelScope.launch {
            kotlinx.coroutines.delay(delayMs)
            // Advance NativeSpeechTranscriber's committedPrefix so already-sent words are never
            // re-emitted on the next turn or on its 30 s dictation restart.
            val liveRemainder = synchronized(utteranceLock) {
                val p = latestLivePartial
                latestLivePartial = ""
                p
            }
            if (liveRemainder.isNotEmpty()) {
                runCatching { chatTranscriber?.updateLiveText("") }
            }
            val toSend = synchronized(utteranceLock) {
                if (liveRemainder.isNotEmpty() && !com.jstar.g1companion.utils.TranscriptProcessor.isGibberish(liveRemainder)) {
                    if (pendingUtteranceBuffer.isNotEmpty()) pendingUtteranceBuffer.append(' ')
                    pendingUtteranceBuffer.append(liveRemainder)
                }
                val text = pendingUtteranceBuffer.toString().trim()
                pendingUtteranceBuffer.clear()
                text
            }
            if (toSend.isEmpty()) return@launch
            if (isLikelyStrayFragment(toSend)) {
                if (com.jstar.g1companion.BuildConfig.DEBUG) {
                    Log.i("AIAssistantVM", "Ignored stray 1-word fragment: '$toSend'")
                }
                synchronized(messageLock) {
                    val staleId = pendingUserMessageId
                    if (staleId != null) {
                        _messages.value = _messages.value.filterNot { it.id == staleId }
                        pendingUserMessageId = null
                    }
                }
                return@launch
            }
            if (com.jstar.g1companion.BuildConfig.DEBUG) {
                Log.i("AIAssistantVM", "Committed voice utterance: '$toSend'")
            }
            if (chatJob?.isActive == true) {
                synchronized(utteranceLock) {
                    queuedUtterance = listOfNotNull(queuedUtterance, toSend).joinToString(" ")
                }
            } else {
                dispatchChatUtterance(toSend)
            }
        }
    }

    private fun dispatchNextQueuedUtterance() {
        val next = synchronized(utteranceLock) {
            val q = queuedUtterance?.trim()?.takeIf { it.isNotEmpty() }
            queuedUtterance = null
            q
        } ?: return
        viewModelScope.launch {
            dispatchChatUtterance(next)
        }
    }

    private fun upsertPendingUserBubble(text: String) {
        synchronized(messageLock) {
            val id = pendingUserMessageId
            if (id != null) {
                _messages.value = _messages.value.map { msg ->
                    if (msg.id == id) msg.copy(text = text) else msg
                }
            } else {
                val msg = AIChatMessage(isUser = true, text = text)
                pendingUserMessageId = msg.id
                _messages.value = _messages.value + msg
            }
        }
    }

    private fun finalizePendingUserBubbleLocked(finalText: String) {
        val id = pendingUserMessageId
        if (id != null) {
            _messages.value = _messages.value.map { msg ->
                if (msg.id == id) msg.copy(text = finalText) else msg
            }
            pendingUserMessageId = null
        } else {
            _messages.value = _messages.value + AIChatMessage(isUser = true, text = finalText)
        }
    }

    /**
     * Sends one utterance to an OpenAI-compatible chat endpoint (`Free Cloud AI (No Key)` via
     * Pollinations.ai, or `deepseek-chat`) with full tool-calling support (`search_web`,
     * `find_place`, `start_navigation`, etc.).
     */
    private fun askCloudChat(text: String, freeCloud: Boolean) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val key = if (freeCloud) "" else settings.deepSeekApiKey.value.trim()
        if (!freeCloud && key.isEmpty()) {
            _errorMessage.value = com.jstar.g1companion.translator.OpenAiErrorMessages.missingKey(
                com.jstar.g1companion.translator.TranslationProvider.DEEPSEEK
            )
            return
        }
        val history = synchronized(messageLock) {
            val turns = _messages.value
                .filterNot { it.id == pendingUserMessageId }
                .takeLast(com.jstar.g1companion.translator.DeepSeekChat.MAX_HISTORY_TURNS)
            finalizePendingUserBubbleLocked(trimmed)
            turns.map { it.isUser to it.text }
        }
        val label = if (freeCloud) "Free Cloud AI" else "DeepSeek"
        val endpoint = if (freeCloud) {
            FREE_CLOUD_ENDPOINT
        } else {
            com.jstar.g1companion.translator.TranslationProvider.DEEPSEEK.endpoint
        }
        val requestModel = if (freeCloud) FREE_CLOUD_REQUEST_MODEL else _selectedModel.value
        _errorMessage.value = null
        _streamingResponse.value = "Thinking\u2026"
        _statusText.value = "Thinking ($label)..."
        if (settings.streamToGlasses.value) {
            runCatching {
                repository.displayManager.initAIDisplay()
                repository.displayManager.streamAIResponse(trimmed, isFinal = false)
            }
        }

        chatJob?.cancel()
        chatJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // For Free Cloud AI (anonymous tier: 1 req / 45s), pre-ground live-fact questions
                // locally FIRST so we get the real answer in a SINGLE LLM request (~2.5 s) without
                // ever burning a second round-trip!
                var preGroundedAnswer: String? = null
                val effectiveUserText = if (freeCloud &&
                    com.jstar.g1companion.transcribe.WebFactSearchProtocol.looksLikeLiveQuery(trimmed)
                ) {
                    _statusText.value = "Checking live web..."
                    val toolJson = executeToolCall(com.jstar.g1companion.transcribe.AIToolCall.SearchWeb(trimmed))
                    preGroundedAnswer = runCatching {
                        org.json.JSONObject(toolJson).optString("answer", "").trim().ifBlank { null }
                    }.getOrNull()
                    if (preGroundedAnswer != null) {
                        "$trimmed\n\n[Live web data: $preGroundedAnswer]\nAnswer the user directly using this live data in 1-2 short plain-text sentences without calling search_web again."
                    } else {
                        trimmed
                    }
                } else {
                    trimmed
                }

                _statusText.value = "Thinking ($label)..."
                val body = com.jstar.g1companion.translator.DeepSeekChat.buildRequestJson(
                    model = requestModel,
                    userText = effectiveUserText,
                    history = history
                )
                val messages = body.getJSONArray("messages")
                var finalReply: String? = null
                var lastToolAnswer: String? = preGroundedAnswer
                var rounds = 0
                while (rounds < 3 && finalReply == null) {
                    rounds++
                    val reqBuilder = okhttp3.Request.Builder()
                        .url(endpoint)
                        .post(body.toString().toRequestBody("application/json".toMediaType()))
                    if (key.isNotEmpty()) {
                        reqBuilder.addHeader("Authorization", "Bearer $key")
                    }
                    val (code, raw) = com.jstar.g1companion.utils.G1HttpClient.client(connectSec = 10, readSec = 45)
                        .newCall(reqBuilder.build()).execute().use { response ->
                            response.code to response.body?.string().orEmpty()
                        }
                    if (code !in 200..299) {
                        Log.e("AIAssistantVM", "$label HTTP $code: ${raw.take(300)}")
                        if (freeCloud && (code == 402 || code == 429)) {
                            // Graceful fallback when anonymous Pollinations hits its 45 s cooldown:
                            // 1) If we already have a clean live web answer, show it immediately.
                            if (!lastToolAnswer.isNullOrBlank()) {
                                finalReply = lastToolAnswer
                                break
                            }
                            // 2) If user has a DeepSeek key, seamlessly answer via DeepSeek.
                            val dsKey = settings.deepSeekApiKey.value.trim()
                            if (dsKey.isNotEmpty()) {
                                val dsBody = com.jstar.g1companion.translator.DeepSeekChat.buildRequestJson(
                                    model = com.jstar.g1companion.translator.TranslationEngine.MODEL_DEEPSEEK_CHAT,
                                    userText = effectiveUserText,
                                    history = history
                                )
                                val dsReq = okhttp3.Request.Builder()
                                    .url(com.jstar.g1companion.translator.TranslationProvider.DEEPSEEK.endpoint)
                                    .addHeader("Authorization", "Bearer $dsKey")
                                    .post(dsBody.toString().toRequestBody("application/json".toMediaType()))
                                    .build()
                                val (dsCode, dsRaw) = com.jstar.g1companion.utils.G1HttpClient.client(connectSec = 10, readSec = 45)
                                    .newCall(dsReq).execute().use { r -> r.code to r.body?.string().orEmpty() }
                                if (dsCode in 200..299) {
                                    finalReply = com.jstar.g1companion.translator.DeepSeekChat.parseReply(dsRaw)
                                    if (finalReply != null) break
                                }
                            }
                        }
                        _errorMessage.value = if (freeCloud) {
                            "Free Cloud AI cooldown (1 reply / 45s without key). Wait a moment or add a DeepSeek key in Settings \u2192 API Keys."
                        } else {
                            com.jstar.g1companion.translator.OpenAiErrorMessages.forStatus(
                                code, raw, com.jstar.g1companion.translator.TranslationProvider.DEEPSEEK
                            )
                        }
                        break
                    }
                    val toolCalls = com.jstar.g1companion.translator.DeepSeekChat.parseToolCalls(raw)
                    if (toolCalls.isNullOrEmpty()) {
                        finalReply = com.jstar.g1companion.translator.DeepSeekChat.parseReply(raw)
                        if (com.jstar.g1companion.BuildConfig.DEBUG) {
                            Log.i("AIAssistantVM", "$label round=$rounds reply=$finalReply")
                        }
                        if (finalReply == null) _errorMessage.value = "$label returned an empty answer."
                        break
                    }
                    if (com.jstar.g1companion.BuildConfig.DEBUG) {
                        Log.i("AIAssistantVM", "$label round=$rounds toolCalls=${toolCalls.map { "${it.name}(${it.arguments})" }}")
                    }
                    com.jstar.g1companion.translator.DeepSeekChat.assistantToolCallMessage(raw)?.let(messages::put)
                    for (call in toolCalls) {
                        val parsed = com.jstar.g1companion.transcribe.AIToolRegistry
                            .parseToolCall(call.name, call.arguments)
                        val result = if (parsed != null) {
                            try {
                                executeToolCall(parsed)
                            } catch (error: Exception) {
                                if (error is kotlinx.coroutines.CancellationException) throw error
                                Log.e("AIAssistantVM", "tool ${call.name} failed", error)
                                """{"error":"tool failed"}"""
                            }
                        } else {
                            """{"error":"unsupported tool"}"""
                        }
                        runCatching {
                            org.json.JSONObject(result).optString("answer", "").trim().ifBlank { null }
                        }.getOrNull()?.let { lastToolAnswer = it }
                        messages.put(
                            com.jstar.g1companion.translator.DeepSeekChat.toolResultMessage(call.id, result)
                        )
                    }
                }
                if (finalReply != null) {
                    synchronized(messageLock) {
                        _messages.value = _messages.value + AIChatMessage(isUser = false, text = finalReply)
                    }
                    if (settings.streamToGlasses.value) {
                        // Finish cleanly on the already-running teleprompter roller instead of
                        // cancelling and re-initing initEvenAIDisplay() mid-packet (which desynced L/R eyes).
                        runCatching { repository.displayManager.streamAIResponse(finalReply, isFinal = true) }
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e("AIAssistantVM", "$label request failed", e)
                _errorMessage.value = e.localizedMessage ?: "$label request failed"
            } finally {
                _streamingResponse.value = ""
                _statusText.value = if (liveTranscriptionController.isListening.value) {
                    "Listening \u2014 ask anything..."
                } else {
                    "Double-tap Left TouchBar or tap Start"
                }
                dispatchNextQueuedUtterance()
            }
        }
    }

    private fun resetChatHistory() {
        utteranceCommitJob?.cancel()
        synchronized(utteranceLock) {
            pendingUtteranceBuffer.clear()
            latestLivePartial = ""
            queuedUtterance = null
        }
        synchronized(messageLock) {
            pendingUserMessageId = null
            activeTurnUserMessageId = null
            _messages.value = emptyList()
        }
        _streamingResponse.value = ""
    }

    fun stopSession() {
        val source = liveTranscriptionController.activeSource
        liveTranscriptionController.stopListening()
        chatPartialJob?.cancel()
        chatPartialJob = null
        utteranceCommitJob?.cancel()
        utteranceCommitJob = null
        synchronized(utteranceLock) {
            pendingUtteranceBuffer.clear()
            latestLivePartial = ""
            queuedUtterance = null
        }
        // Return the controller to the realtime socket so the next session behaves normally.
        if (chatTranscriber != null) {
            chatTranscriber?.onFinalPhrase = null
            liveTranscriptionController.transcriber = aiClient
            chatTranscriber = null
        }
        if (lfmInitialized) lfmLlama.abort()
        chatJob?.cancel()
        chatJob = null
        synchronized(messageLock) {
            val staleId = pendingUserMessageId
            if (staleId != null) {
                _messages.value = _messages.value.filterNot { it.id == staleId && (it.text == "Listening..." || it.text == "...") }
            }
            pendingUserMessageId = null
            activeTurnUserMessageId = null
        }
        _streamingResponse.value = ""
        _statusText.value = "Double-tap Left TouchBar or tap Start"
        repository.displayManager.stopNativeMode()
        g1AudioJob?.cancel()
        if (source == MicLoopbackController.AudioSource.GLASSES) {
            g1AudioJob = viewModelScope.launch { repository.connectedG1?.setMicEnabled(false) }
        }
    }

    /**
     * Starts a fresh conversation: the current one is archived to History first, and listening
     * continues if the session was running, so "New chat" never drops you out of hands-free mode.
     */
    fun startNewChat() {
        val wasListening = liveTranscriptionController.isListening.value
        persistHistorySession()
        clearChat()
        refreshAssistantHistory()
        if (wasListening) {
            _statusText.value = "Listening \u2014 ask anything..."
        }
    }

    fun clearChat() {
        synchronized(messageLock) {
            pendingUserMessageId = null
            activeTurnUserMessageId = null
            _messages.value = emptyList()
        }
        _streamingResponse.value = ""
        _errorMessage.value = null
        if (!liveTranscriptionController.isListening.value) {
            _statusText.value = "Double-tap Left TouchBar or tap Start"
        }
    }

    /**
     * Writes the current conversation to [AssistantHistoryStore] and refreshes [assistantHistory].
     *
     * A session with no user line is not worth a row, so it is skipped.
     */
    private fun persistHistorySession() {
        val startMs = historySessionStartMs
        historySessionStartMs = 0L
        if (startMs <= 0L) return
        val snapshot = synchronized(messageLock) { _messages.value }
        val userLines = snapshot.filter { it.isUser }.map { it.text }.filter { it.isNotBlank() }
        if (userLines.isEmpty()) return
        runCatching {
            historyStore.save(
                com.jstar.g1companion.ui2.data.AssistantConversation(
                    id = System.currentTimeMillis(),
                    startedAtMillis = startMs,
                    title = com.jstar.g1companion.ui2.data.ConversationTitles
                        .fromFirstUserLine(userLines.first()),
                    turns = snapshot.size
                )
            )
        }.onFailure { Log.w("AIAssistantVM", "Could not save assistant history: ${it.message}") }
        _assistantHistory.value = historyStore.all()
    }

    /** Re-reads the history rows (call when the history screen resumes). */
    fun refreshAssistantHistory() {
        _assistantHistory.value = historyStore.all()
    }

    /** Deletes a single saved conversation from AI history. */
    fun deleteAssistantHistory(id: Long) {
        historyStore.delete(id)
        _assistantHistory.value = historyStore.all()
    }

    override fun onCleared() {
        // A session still running when the ViewModel dies must not lose its transcript.
        persistHistorySession()
        if (lfmInitialized) {
            lfmLlama.abort()
            lfmLlama.close()
        }
        stopSession()
        liveTranscriptionController.release()
        super.onCleared()
    }
}

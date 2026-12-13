package com.example.fahrplan.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fahrplan.controller.LiveTranscriptionController
import com.example.fahrplan.controller.MicLoopbackController
import com.example.fahrplan.core.G1Event
import com.example.fahrplan.navigate.LocationToolService
import com.example.fahrplan.navigate.PlaceResultFormatter
import com.example.fahrplan.navigate.UserLocationDetails
import com.example.fahrplan.repository.G1Repository
import com.example.fahrplan.transcribe.AIToolCall
import com.example.fahrplan.transcribe.RealtimeAIClient
import com.example.fahrplan.transcribe.WebFactSearchService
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

    val aiModelOptions = listOf("gpt-realtime-2.1-mini")
    val isConnected = repository.isConnected

    private val _selectedModel = MutableStateFlow("gpt-realtime-2.1-mini")
    val selectedModel = _selectedModel.asStateFlow()

    private val aiClient = RealtimeAIClient(viewModelScope, settings.apiKey.value)
    private val locationToolService = LocationToolService(application)
    private val webFactSearchService = WebFactSearchService()
    @Volatile private var cachedLocationDetails: UserLocationDetails? = null
    val liveTranscriptionController = LiveTranscriptionController(application, viewModelScope, aiClient)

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

    private var g1AudioJob: Job? = null
    private var lastTriggerMs: Long = 0L
    private val messageLock = Any()
    private var pendingUserMessageId: Long? = null
    private var activeTurnUserMessageId: Long? = null

    init {
        settings.apiKey.onEach { aiClient.apiKey = it }.launchIn(viewModelScope)
        settings.isHighPassEnabled.onEach { liveTranscriptionController.highPassEnabled = it }.launchIn(viewModelScope)
        settings.isRNNoiseEnabled.onEach { liveTranscriptionController.rnNoiseEnabled = it }.launchIn(viewModelScope)
        settings.isDeepFilterEnabled.onEach { liveTranscriptionController.deepFilterEnabled = it }.launchIn(viewModelScope)
        settings.deepFilterStrength.onEach { liveTranscriptionController.deepFilterStrength = it }.launchIn(viewModelScope)
        settings.isHardwareNSEnabled.onEach { liveTranscriptionController.hardwareNSEnabled = it }.launchIn(viewModelScope)
        settings.isHardwareAGCEnabled.onEach { liveTranscriptionController.hardwareAGCEnabled = it }.launchIn(viewModelScope)
        settings.audioGain.onEach { liveTranscriptionController.audioGain = it }.launchIn(viewModelScope)
        settings.isAdaptiveMicGainEnabled.onEach { liveTranscriptionController.adaptiveMicGainEnabled = it }.launchIn(viewModelScope)
        settings.isAutoAdaptiveAudioEnabled.onEach { liveTranscriptionController.autoAdaptiveAudioEnabled = it }.launchIn(viewModelScope)
        settings.isNeuralAdaptiveAudioEnabled.onEach { liveTranscriptionController.neuralAdaptiveAudioEnabled = it }.launchIn(viewModelScope)
        settings.developerMode.onEach { liveTranscriptionController.telemetryEnabled = it }.launchIn(viewModelScope)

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
                }
            }
        }.launchIn(viewModelScope)

        aiClient.isConnected.onEach { connected ->
            if (connected) _errorMessage.value = null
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
            _statusText.value = "Chat open — speak again or double-tap Right to close"
            if (settings.streamToGlasses.value) {
                repository.displayManager.streamAIResponse(finalText, isFinal = true)
            }
        }

        aiClient.onToolCall = { callId, toolCall ->
            when (toolCall) {
                is AIToolCall.SearchWeb -> {
                    _statusText.value = "Searching web: ${toolCall.query}..."
                    if (settings.streamToGlasses.value) {
                        repository.displayManager.setAIThinking()
                    }
                    viewModelScope.launch {
                        val outputJson = webFactSearchService.search(
                            query = toolCall.query,
                            location = cachedLocationDetails,
                            apiKey = settings.apiKey.value
                        )
                        Log.i("AIAssistantVM", "search_web('${toolCall.query}') completed")
                        aiClient.sendToolResult(callId, outputJson, triggerResponse = true)
                    }
                }
                is AIToolCall.FindPlace -> {
                    _statusText.value = "Searching web for ${toolCall.query} nearby..."
                    viewModelScope.launch {
                        val outputJson = locationToolService.searchPlacesWithWeb(
                            query = toolCall.query,
                            travelMode = toolCall.mode,
                            apiKey = settings.apiKey.value
                        )
                        Log.i("AIAssistantVM", "find_place('${toolCall.query}') completed")
                        aiClient.sendToolResult(callId, outputJson, triggerResponse = true)
                    }
                }
                is AIToolCall.StartNavigation -> {
                    val summary = "Starting ${toolCall.mode} navigation to ${toolCall.destination}..."
                    _streamingResponse.value = ""
                    synchronized(messageLock) {
                        _messages.value = _messages.value + AIChatMessage(isUser = false, text = summary)
                    }
                    _statusText.value = summary
                    val ackJson = org.json.JSONObject()
                        .put("status", "navigation_started")
                        .put("destination", toolCall.destination)
                        .put("mode", toolCall.mode)
                        .toString()
                    aiClient.sendToolResult(callId, ackJson, triggerResponse = false)
                    _toolActions.tryEmit(toolCall)
                }
                is AIToolCall.OpenLiveTranslation -> {
                    val summary = "Opening Live Translation..."
                    _streamingResponse.value = ""
                    synchronized(messageLock) {
                        _messages.value = _messages.value + AIChatMessage(isUser = false, text = summary)
                    }
                    _statusText.value = summary
                    aiClient.sendToolResult(callId, """{"status":"ok"}""", triggerResponse = false)
                    _toolActions.tryEmit(toolCall)
                }
                is AIToolCall.OpenTranscribe -> {
                    val summary = "Opening Live Transcribe..."
                    _streamingResponse.value = ""
                    synchronized(messageLock) {
                        _messages.value = _messages.value + AIChatMessage(isUser = false, text = summary)
                    }
                    _statusText.value = summary
                    aiClient.sendToolResult(callId, """{"status":"ok"}""", triggerResponse = false)
                    _toolActions.tryEmit(toolCall)
                }
            }
        }
    }

    fun setModel(model: String) {
        _selectedModel.value = model
        aiClient.model = model
    }

    private fun friendlyError(raw: String): String = when {
        raw.contains("credits", ignoreCase = true) ->
            "OpenAI credits are exhausted. Add credits or use another API key in Settings \u2192 API Keys."
        raw.contains("invalid", ignoreCase = true) || raw.contains("401") ->
            "OpenAI API key is invalid. Update it in Settings \u2192 API Keys."
        raw.contains("missing", ignoreCase = true) ->
            "OpenAI API key missing. Add it in Settings \u2192 API Keys."
        else -> raw
    }

    fun startSession() {
        if (liveTranscriptionController.isListening.value) return
        _errorMessage.value = null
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

    fun stopSession() {
        val source = liveTranscriptionController.activeSource
        liveTranscriptionController.stopListening()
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

    override fun onCleared() {
        stopSession()
        liveTranscriptionController.release()
        super.onCleared()
    }
}

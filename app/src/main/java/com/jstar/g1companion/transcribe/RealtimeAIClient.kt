package com.jstar.g1companion.transcribe

import android.util.Base64
import android.util.Log
import com.jstar.g1companion.BuildConfig
import com.jstar.g1companion.translator.AudioConverter
import com.jstar.g1companion.utils.CloudSilenceSuppressor
import com.jstar.g1companion.utils.G1HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject

/**
 * All-in-one OpenAI Realtime voice-in -> streaming text-out AI assistant client.
 * Implements TranscriberEngine so it plugs directly into LiveTranscriptionService
 * (Phone / Bluetooth Headphone / G1 Glasses mic + DSP + background Foreground Service).
 */
class RealtimeAIClient(
    private val scope: CoroutineScope,
    override var apiKey: String = BuildConfig.OPENAI_API_KEY
) : TranscriberEngine {

    companion object {
        private const val TAG = "RealtimeAIClient"
        private const val BASE_WS_URL = "wss://api.openai.com/v1/realtime?model="
        /** Reconnects the old loop did forever, once every 1.5 s. */
        private const val MAX_RECONNECT_ATTEMPTS = 5
        private const val INITIAL_RECONNECT_DELAY_MS = 1_000L
        private const val MAX_RECONNECT_DELAY_MS = 15_000L
        /** Audio queued for the peer above this is dropped rather than delaying it further. */
        private const val MAX_QUEUED_AUDIO_BYTES = 512L * 1024L
    }

    var onUserSpeechStarted: (() -> Unit)? = null
    var onUserTranscript: ((String) -> Unit)? = null
    var onAIResponseStart: (() -> Unit)? = null
    var onAIResponseDelta: ((String) -> Unit)? = null
    var onAIResponseDone: ((String) -> Unit)? = null
    var onToolCall: ((callId: String, toolCall: AIToolCall) -> Unit)? = null

    override var onFinalPhrase: ((String) -> Unit)? = null
    override var sourceLanguage: String = "en"
    override var vadSensitivity: String = "NORMAL"
    override var isCloudVadEnabled: Boolean = true
    override val shouldBypassNoiseReduction: Boolean = false
    @Volatile var locationContext: String? = null

    override var model: String = "gpt-realtime-2.1-mini"
        set(value) {
            if (field != value) {
                field = value
                if (_isConnected.value) {
                    stop()
                    start()
                }
            }
        }

    // readTimeout(0) = no read timeout; the session is a long-lived WebSocket.
    private val client: OkHttpClient = G1HttpClient.client(connectSec = 15, readSec = 0)

    private val cloudSilenceSuppressor = CloudSilenceSuppressor("NORMAL")

    @Volatile private var webSocket: WebSocket? = null
    @Volatile private var lifecycleGeneration = 0
    private val currentResponse = StringBuilder()
    /** Guards [currentResponse] (written on the WebSocket thread, read on stop()/clearLive()). */
    private val responseLock = Any()

    /** Consecutive reconnect attempts for the current generation; reset on a successful open. */
    private var reconnectAttempt = 0

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _isLocalInitializing = MutableStateFlow(false)
    override val isLocalInitializing: StateFlow<Boolean> = _isLocalInitializing.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    override val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    override val error: StateFlow<String?> = _error.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    override val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    override fun start() {
        val key = apiKey.trim()
        if (key.isEmpty() || key == "KEY_NOT_FOUND") {
            _error.value = "OpenAI API key missing. Add it in Settings."
            return
        }
        val gen = ++lifecycleGeneration
        _error.value = null
        synchronized(responseLock) { currentResponse.clear() }
        // Close any session still open from a previous start(); the old socket kept streaming to a
        // server that no longer had a listener.
        webSocket?.close(1000, "Restart")
        webSocket = null
        reconnectAttempt = 0
        connect(gen)
    }

    private fun connect(gen: Int) {
        val request = Request.Builder()
            .url("$BASE_WS_URL$model")
            .addHeader("Authorization", "Bearer ${apiKey.trim()}")
            .build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                if (gen != lifecycleGeneration) {
                    ws.close(1000, "Stale")
                    return
                }
                _isConnected.value = true
                _error.value = null
                reconnectAttempt = 0
                sendSessionUpdate(ws)
                Log.i(TAG, "Connected to Realtime AI ($model)")
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (gen != lifecycleGeneration) return
                handleMessage(text)
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (gen != lifecycleGeneration) return
                Log.e(TAG, "Realtime AI connection failed: ${t.message}")
                _isConnected.value = false
                val code = response?.code ?: 0
                if (code == 401 || code == 403) {
                    // Retrying a rejected key just hammers the API and hides the real problem.
                    _error.value = "OpenAI rejected the API key (HTTP $code). Check Settings."
                    lifecycleGeneration++
                    webSocket = null
                    return
                }
                _error.value = "AI connection error: ${t.localizedMessage ?: "Disconnected"}"
                reconnectAttempt++
                if (reconnectAttempt > MAX_RECONNECT_ATTEMPTS) {
                    _error.value = "AI connection lost after $MAX_RECONNECT_ATTEMPTS attempts."
                    return
                }
                val backoffMs = (INITIAL_RECONNECT_DELAY_MS shl (reconnectAttempt - 1))
                    .coerceAtMost(MAX_RECONNECT_DELAY_MS)
                val attempt = reconnectAttempt
                scope.launch(Dispatchers.IO) {
                    delay(backoffMs)
                    if (gen == lifecycleGeneration && attempt == reconnectAttempt) connect(gen)
                }
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (gen == lifecycleGeneration) _isConnected.value = false
            }
        })
    }

    private fun sendSessionUpdate(socket: WebSocket) {
        val todayIso = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val locationLine = locationContext?.takeIf { it.isNotBlank() }?.let { "\n$it" } ?: ""
        val instructions = """
            You are a concise, helpful AI assistant displayed on Even Realities G1 smart glasses.
            Today's date is $todayIso.
            Keep answers short, direct, and easy to read on a 4-line heads-up display (1-3 short sentences unless asked for more).
            Use plain ASCII punctuation (no markdown formatting, bullet symbols, or emojis).
            Maintain conversation context across turns.
            You have tools to search live web facts, query nearby places, and launch apps on the glasses:
            - search_web: search the live web for up-to-date facts, news, weather, sports scores, prices, current events, or anything you are unsure about. Use this proactively instead of guessing or saying your knowledge is outdated.
            - find_place: look up nearest places, distance, walking/driving ETA, and GPS coordinates WITHOUT opening Maps. Use when the user asks where something is, what's nearest, or how far away it is.
            - start_navigation: launch Google Maps turn-by-turn navigation ONLY when the user explicitly asks to navigate or take them somewhere (pass full specific place name + street address + city/postcode, mode: walking/driving/bicycling, and optional maps_url).
            - open_live_translation: open/start live translation (pass source_language and/or target_language if mentioned).
            - open_transcribe: open/start live captions or transcribe.$locationLine
        """.trimIndent()

        val session = JSONObject()
            .put("type", "realtime")
            .put("instructions", instructions)
            .put("tools", AIToolRegistry.buildToolsJson())
            .put("tool_choice", "auto")
            .put(
                "audio",
                JSONObject().put(
                    "input",
                    JSONObject().put(
                        "transcription",
                        JSONObject().put("model", "gpt-realtime-whisper")
                    )
                )
            )
            .put("output_modalities", JSONArray().apply { put("text") })

        socket.send(JSONObject().put("type", "session.update").put("session", session).toString())
    }

    override fun sendAudio(pcm: ByteArray) {
        if (!_isConnected.value || pcm.isEmpty()) return
        // Stream directly to OpenAI Realtime server_vad so narrowband Bluetooth HFP/SCO mics
        // are never dropped by local 48kHz WebRTC VAD.
        val socket = webSocket ?: return
        // If the socket is already backlogged, drop this frame instead of letting the queue grow
        // without bound: the server would receive audio seconds late, which is worse than losing it.
        if (socket.queueSize() > MAX_QUEUED_AUDIO_BYTES) {
            Log.w(TAG, "Dropping audio frame: ${socket.queueSize()} bytes queued")
            return
        }
        val resampled = AudioConverter.resample48To24(pcm)
        val audioB64 = Base64.encodeToString(resampled, Base64.NO_WRAP)
        socket.send(
            JSONObject()
                .put("type", "input_audio_buffer.append")
                .put("audio", audioB64)
                .toString()
        )
    }

    override fun commitAudio() {
        webSocket?.send(JSONObject().put("type", "input_audio_buffer.commit").toString())
    }

    fun sendToolResult(callId: String, outputJson: String, triggerResponse: Boolean = false) {
        if (callId.isBlank()) return
        val item = JSONObject()
            .put("type", "function_call_output")
            .put("call_id", callId)
            .put("output", outputJson)
        webSocket?.send(
            JSONObject()
                .put("type", "conversation.item.create")
                .put("item", item)
                .toString()
        )
        if (triggerResponse) {
            webSocket?.send(JSONObject().put("type", "response.create").toString())
        }
    }

    override fun stop() {
        lifecycleGeneration++
        _isConnected.value = false
        webSocket?.close(1000, "Stopped")
        webSocket = null
        reconnectAttempt = 0
        clearResponse()
        _partialTranscript.value = ""
    }

    override fun clearLive() {
        clearResponse()
        _partialTranscript.value = ""
    }

    override fun updateLiveText(newText: String) {
        _partialTranscript.value = newText
    }

    override fun release() {
        stop()
    }

    /** Appends a delta under the response lock and returns the accumulated text. */
    private fun appendResponse(delta: String): String = synchronized(responseLock) {
        currentResponse.append(delta)
        currentResponse.toString()
    }

    private fun currentResponseText(): String = synchronized(responseLock) { currentResponse.toString() }

    private fun clearResponse() = synchronized(responseLock) { currentResponse.clear() }

    private fun handleMessage(text: String) {
        try {
            val json = JSONObject(text)
            val eventType = json.optString("type")
            if (eventType != "response.output_text.delta" && eventType != "response.text.delta") {
                Log.d(TAG, "Event: $eventType")
            }
            when (eventType) {
                "input_audio_buffer.speech_started" -> {
                    onUserSpeechStarted?.invoke()
                }
                "conversation.item.input_audio_transcription.completed" -> {
                    val userText = json.optString("transcript").trim()
                    if (userText.isNotEmpty()) {
                        onUserTranscript?.invoke(userText)
                    }
                }
                "response.created" -> {
                    clearResponse()
                    _partialTranscript.value = ""
                    onAIResponseStart?.invoke()
                }
                "response.output_text.delta", "response.text.delta" -> {
                    val delta = json.optString("delta")
                    if (delta.isNotEmpty()) {
                        val full = appendResponse(delta)
                        _partialTranscript.value = full
                        onAIResponseDelta?.invoke(full)
                    }
                }
                "response.output_text.done", "response.text.done" -> {
                    val finalText = json.optString("text").ifBlank { currentResponseText() }.trim()
                    if (finalText.isNotEmpty()) {
                        onAIResponseDone?.invoke(finalText)
                    }
                }
                "response.function_call_arguments.done" -> {
                    val name = json.optString("name", "")
                    val args = json.optString("arguments", "{}")
                    val callId = json.optString("call_id", "")
                    Log.i(TAG, "Tool call received: $name($args)")
                    val toolCall = AIToolRegistry.parseToolCall(name, args)
                    if (toolCall != null) {
                        onToolCall?.invoke(callId, toolCall)
                    }
                }
                "error" -> {
                    val msg = json.optJSONObject("error")?.optString("message") ?: "Realtime AI error"
                    Log.e(TAG, "Server error: $msg")
                    _error.value = msg
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Parse error", e)
        }
    }
}

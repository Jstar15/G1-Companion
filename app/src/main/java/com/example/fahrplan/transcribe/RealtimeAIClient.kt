package com.example.fahrplan.transcribe

import android.util.Base64
import android.util.Log
import com.example.fahrplan.BuildConfig
import com.example.fahrplan.translator.AudioConverter
import com.example.fahrplan.utils.CloudSilenceSuppressor
import com.example.fahrplan.utils.SafeProxySelector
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
import java.util.concurrent.TimeUnit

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
    override var vadSilenceFrames: Int = 35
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

    private val client = OkHttpClient.Builder()
        .proxySelector(SafeProxySelector())
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .build()

    private val cloudSilenceSuppressor = CloudSilenceSuppressor("NORMAL")

    @Volatile private var webSocket: WebSocket? = null
    @Volatile private var lifecycleGeneration = 0
    private val currentResponse = StringBuilder()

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
        currentResponse.clear()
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
                _error.value = "AI connection error: ${t.localizedMessage ?: "Disconnected"}"
                scope.launch(Dispatchers.IO) {
                    delay(1500)
                    if (gen == lifecycleGeneration) connect(gen)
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
        currentResponse.clear()
        _partialTranscript.value = ""
    }

    override fun clearLive() {
        currentResponse.clear()
        _partialTranscript.value = ""
    }

    override fun updateLiveText(newText: String) {
        _partialTranscript.value = newText
    }

    override fun release() {
        stop()
    }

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
                    currentResponse.clear()
                    _partialTranscript.value = ""
                    onAIResponseStart?.invoke()
                }
                "response.output_text.delta", "response.text.delta" -> {
                    val delta = json.optString("delta")
                    if (delta.isNotEmpty()) {
                        currentResponse.append(delta)
                        val full = currentResponse.toString()
                        _partialTranscript.value = full
                        onAIResponseDelta?.invoke(full)
                    }
                }
                "response.output_text.done", "response.text.done" -> {
                    val finalText = json.optString("text").ifBlank { currentResponse.toString() }.trim()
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

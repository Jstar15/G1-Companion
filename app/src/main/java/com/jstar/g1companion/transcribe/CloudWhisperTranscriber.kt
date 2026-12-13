package com.jstar.g1companion.transcribe

import android.util.Base64
import android.util.Log
import com.jstar.g1companion.BuildConfig
import com.jstar.g1companion.translator.AudioConverter
import com.jstar.g1companion.utils.WhisperTranscriptFilter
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
import com.jstar.g1companion.utils.G1HttpClient
import org.json.JSONArray
import org.json.JSONObject

class CloudWhisperTranscriber(
    private val scope: CoroutineScope,
    override var apiKey: String = BuildConfig.OPENAI_API_KEY,
    initialVadSensitivity: String = "NORMAL"
) : TranscriberEngine {

    override var onFinalPhrase: ((String) -> Unit)? = null

    override var vadSensitivity: String = initialVadSensitivity

    override var isCloudVadEnabled: Boolean = true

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


    override val shouldBypassNoiseReduction: Boolean
        get() = false

    private val stateLock = Any()
    private val transcriptLock = Any()

    /** Stops `.completed` from re-appending text that already arrived as `.delta` events. */
    private val transcriptDeduper = com.jstar.g1companion.utils.RealtimeTranscriptDeduper()

    @Volatile
    private var lifecycleGeneration = 0

    override var sourceLanguage: String = "th"
        set(value) {
            if (field != value) {
                field = value
                _partialTranscript.value = ""
                updateSessionIfConnected()
            }
        }

    private fun updateSessionIfConnected() {
        if (_isConnected.value) {
            webSocket?.let { sendSessionUpdate(it) }
        }
    }

    companion object {
        private const val TAG = "CloudWhisperTranscribe"
        private const val BASE_WS_URL = "wss://api.openai.com/v1/realtime?model="
        private const val MAX_PARTIAL_TRANSCRIPT_CHARS = 4_000
        private const val MAX_RECONNECT_ATTEMPTS = 5
        private const val INITIAL_RECONNECT_DELAY_MS = 500L
        private const val MAX_RECONNECT_DELAY_MS = 5_000L
    }

    // readTimeout(0) = no read timeout; the session is a long-lived WebSocket.
    private val client: OkHttpClient = G1HttpClient.client(connectSec = 15, readSec = 0)

    @Volatile
    private var webSocket: WebSocket? = null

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
        if (_isConnected.value || webSocket != null) return
        val generation = synchronized(stateLock) { ++lifecycleGeneration }
        scope.launch(Dispatchers.IO) {
            try {
                _error.value = null
                connect(generation, attempt = 0)
            } catch (e: Exception) {
                if (generation == lifecycleGeneration) {
                    _error.value = e.message ?: "Start failed"
                    scheduleReconnect(generation, attempt = 0)
                }
            }
        }
    }

    private fun connect(generation: Int, attempt: Int) {
        if (generation != lifecycleGeneration) return

        val request = Request.Builder()
            .url(BASE_WS_URL + model)
            .addHeader("Authorization", "Bearer $apiKey")
            .build()

        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (generation != lifecycleGeneration) {
                    webSocket.close(1000, "Stale connection")
                    return
                }
                _isConnected.value = true
                _error.value = null
                sendSessionUpdate(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (generation == lifecycleGeneration) handleMessage(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (generation != lifecycleGeneration) return
                if (this@CloudWhisperTranscriber.webSocket === webSocket) this@CloudWhisperTranscriber.webSocket = null
                _isConnected.value = false
                _error.value = t.message
                val code = response?.code ?: 0
                if (code == 401 || code == 403) {
                    Log.e(TAG, "Realtime API rejected the API key (HTTP $code); not retrying")
                    synchronized(stateLock) { lifecycleGeneration++ }
                    return
                }
                scheduleReconnect(generation, attempt + 1)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (generation != lifecycleGeneration) return
                if (this@CloudWhisperTranscriber.webSocket === webSocket) this@CloudWhisperTranscriber.webSocket = null
                _isConnected.value = false
                if (code != 1000) scheduleReconnect(generation, attempt + 1)
            }
        })

        if (generation == lifecycleGeneration) {
            webSocket = socket
        } else {
            socket.close(1000, "Stale connection")
        }
    }

    private fun scheduleReconnect(generation: Int, attempt: Int) {
        if (attempt > MAX_RECONNECT_ATTEMPTS) return

        val delayMs = (INITIAL_RECONNECT_DELAY_MS * (1L shl (attempt - 1).coerceAtLeast(0)))
            .coerceAtMost(MAX_RECONNECT_DELAY_MS)

        scope.launch(Dispatchers.IO) {
            delay(delayMs)
            if (generation == lifecycleGeneration && !_isConnected.value && webSocket == null) {
                connect(generation, attempt)
            }
        }
    }

    private fun sendSessionUpdate(socket: WebSocket) {
        val languageName = when (sourceLanguage.lowercase()) {
            "ar" -> "Arabic"
            "bn" -> "Bengali"
            "cs" -> "Czech"
            "da" -> "Danish"
            "de" -> "German"
            "el" -> "Greek"
            "en" -> "English"
            "es" -> "Spanish"
            "fi" -> "Finnish"
            "fr" -> "French"
            "gu" -> "Gujarati"
            "he" -> "Hebrew"
            "hi" -> "Hindi"
            "hu" -> "Hungarian"
            "id" -> "Indonesian"
            "it" -> "Italian"
            "ja" -> "Japanese"
            "km" -> "Khmer"
            "kn" -> "Kannada"
            "ko" -> "Korean"
            "lo" -> "Lao"
            "ml" -> "Malayalam"
            "mr" -> "Marathi"
            "ms" -> "Malay"
            "my" -> "Burmese"
            "ne" -> "Nepali"
            "nl" -> "Dutch"
            "no" -> "Norwegian"
            "pa" -> "Punjabi"
            "pl" -> "Polish"
            "pt" -> "Portuguese"
            "ro" -> "Romanian"
            "ru" -> "Russian"
            "sv" -> "Swedish"
            "ta" -> "Tamil"
            "te" -> "Telugu"
            "th" -> "Thai"
            "tl" -> "Tagalog"
            "tr" -> "Turkish"
            "uk" -> "Ukrainian"
            "ur" -> "Urdu"
            "vi" -> "Vietnamese"
            "zh" -> "Chinese"
            else -> java.util.Locale.forLanguageTag(sourceLanguage).displayLanguage.ifEmpty { sourceLanguage }
        }

        val instructions = """
            You are a strict, unilingual transcription engine. Your ONLY job is to transcribe speech in $languageName.
            Follow these rules absolutely:
            1. If the audio is in $languageName, output exactly what they said in $languageName.
            2. ${
                if (languageName.equals("English", ignoreCase = true)) {
                    "If the audio is in ANY other language, IGNORE IT. Output absolutely nothing."
                } else {
                    // English is the most common stray language in noisy audio; it is only an
                    // exception when it is not the language we are transcribing.
                    "If the audio is in English or ANY other language, IGNORE IT. Output absolutely nothing."
                }
            }
            3. NEVER translate speech from one language to another. 
            4. NEVER answer questions or act like an assistant.
        """.trimIndent()

        val session = JSONObject()
            .put("type", "realtime")
            .put("instructions", instructions)
            .put(
                "audio",
                JSONObject()
                    .put(
                        "input",
                        JSONObject()
                            .put(
                                "transcription",
                                JSONObject()
                                    .put("model", "gpt-realtime-whisper")
                                    .put("language", sourceLanguage)
                            )
                    )
            )
            .put("output_modalities", JSONArray().apply { put("text") })

        val sent = socket.send(JSONObject().put("type", "session.update").put("session", session).toString())
        if (!sent) Log.w(TAG, "Failed to send session.update")
    }

    override fun sendAudio(pcm: ByteArray) {
        if (!_isConnected.value || pcm.isEmpty()) return
        sendRealtimeAudioFrame(pcm)
    }

    private fun sendRealtimeAudioFrame(pcm: ByteArray) {
        val socket = webSocket ?: return
        val resampled = AudioConverter.resample48To24(pcm)
        val audio = Base64.encodeToString(resampled, Base64.NO_WRAP)
        val sent = socket.send(JSONObject().put("type", "input_audio_buffer.append").put("audio", audio).toString())
        if (!sent) handleRealtimeSendFailure(socket)
    }

    override fun commitAudio() {
        val socket = webSocket ?: return
        val sent = socket.send(JSONObject().put("type", "input_audio_buffer.commit").toString())
        if (!sent) handleRealtimeSendFailure(socket)
    }

    private fun handleRealtimeSendFailure(socket: WebSocket) {
        val generation = lifecycleGeneration
        if (webSocket !== socket || generation != lifecycleGeneration) return

        Log.w(TAG, "Realtime websocket send failed")
        webSocket = null
        _isConnected.value = false
        socket.close(1001, "Send failed")
        scheduleReconnect(generation, attempt = 1)
    }

    private fun handleMessage(text: String) {
        try {
            val json = JSONObject(text)
            when (json.optString("type")) {
                "conversation.item.input_audio_transcription.delta" -> {
                    val delta = json.optString("delta")
                    if (WhisperTranscriptFilter.isUseful(delta)) {
                        transcriptDeduper.onDelta(json.optString("item_id"))
                        appendTranscript(delta)
                    }
                }

                "conversation.item.input_audio_transcription.completed" -> {
                    // The completed event carries the final text for one utterance. Without this
                    // branch Walkie's cloud ASR never produced a final phrase at all; only deltas
                    // were appended to the running partial.
                    val finalText = json.optString("transcript").trim()
                    if (finalText.isNotEmpty() && WhisperTranscriptFilter.isUseful(finalText)) {
                        // `.completed` repeats the whole utterance, so appending it after deltas
                        // doubled every phrase. onFinalPhrase always fires: the pipeline needs the
                        // final phrase even when the text already streamed in.
                        if (transcriptDeduper.shouldAppendOnCompleted(json.optString("item_id"))) {
                            appendTranscript(finalText)
                        }
                        onFinalPhrase?.invoke(finalText)
                    }
                }

                "error" -> {
                    val message = json.optJSONObject("error")?.optString("message")
                    _error.value = message
                    val code = json.optJSONObject("error")?.optString("code").orEmpty()
                    if (code.contains("auth", ignoreCase = true) ||
                        code.contains("api_key", ignoreCase = true) ||
                        message?.contains("401") == true ||
                        message?.contains("403") == true
                    ) {
                        // Retrying an authentication failure just burns quota and keeps the UI in
                        // a reconnect loop; surface it instead.
                        Log.e(TAG, "Auth error from realtime API; stopping reconnects: $message")
                        synchronized(stateLock) { lifecycleGeneration++ }
                        webSocket?.close(1000, "Auth failure")
                        webSocket = null
                        _isConnected.value = false
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Parse error", e)
        }
    }

    private fun appendTranscript(text: String) {
        if (!WhisperTranscriptFilter.isUseful(text)) return

        synchronized(transcriptLock) {
            val updated = _partialTranscript.value + text
            _partialTranscript.value = WhisperTranscriptFilter.trimToMaxLength(
                updated,
                MAX_PARTIAL_TRANSCRIPT_CHARS
            )
        }
    }

    override fun updateLiveText(newText: String) {
        synchronized(transcriptLock) {
            _partialTranscript.value = WhisperTranscriptFilter.trimToMaxLength(
                newText,
                MAX_PARTIAL_TRANSCRIPT_CHARS
            )
        }
    }

    override fun clearLive() {
        transcriptDeduper.clear()
        synchronized(transcriptLock) {
            _partialTranscript.value = ""
        }
    }

    override fun stop() {
        val socketToClose = webSocket
        synchronized(stateLock) {
            lifecycleGeneration++
            webSocket = null
            _isConnected.value = false
        }
        transcriptDeduper.clear()
        synchronized(transcriptLock) {
            _partialTranscript.value = ""
        }

        socketToClose?.close(1000, "Stopped")
    }

    override fun release() {
        stop()
    }
}

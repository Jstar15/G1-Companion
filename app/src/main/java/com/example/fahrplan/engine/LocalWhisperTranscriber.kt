package com.example.fahrplan.engine

import android.content.Context
import android.util.Base64
import android.util.Log
import com.example.fahrplan.BuildConfig
import com.example.fahrplan.translator.AudioConverter
import com.example.fahrplan.translator.WhisperModelType
import com.example.fahrplan.translator.WhisperRecognizer
import com.example.fahrplan.utils.CloudSilenceSuppressor
import com.example.fahrplan.utils.LocalVoiceSegmenter
import com.example.fahrplan.utils.WhisperTranscriptFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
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

class LocalWhisperTranscriber(
    private val scope: CoroutineScope,
    private val context: Context,
    override var apiKey: String = BuildConfig.OPENAI_API_KEY,
    initialVadSensitivity: String = "NORMAL",
    initialVadSilenceFrames: Int = 45
) : TranscriberEngine {
    override var onFinalPhrase: ((String) -> Unit)? = null

    override var vadSensitivity: String = initialVadSensitivity
        set(value) {
            if (field != value) {
                field = value
                cloudSilenceSuppressor.vadSensitivityMode = value
            }
        }

    override var isCloudVadEnabled: Boolean = true
        set(value) {
            field = value
            cloudSilenceSuppressor.isEnabled = value
        }

    override var model: String = "gpt-realtime-2.1-mini"
        set(value) {
            if (field != value) {
                val wasLocal = field.startsWith("Local", ignoreCase = true)
                val isLocal = value.startsWith("Local", ignoreCase = true)
                field = value

                if (wasLocal || isLocal || _isConnected.value) {
                    stop()
                    start()
                }
            }
        }

    override var vadSilenceFrames: Int = initialVadSilenceFrames
        set(value) {
            if (field != value) {
                field = value
                localVoiceSegmenter.requiredSilenceFrames = value
            }
        }

    override val shouldBypassNoiseReduction: Boolean
        get() = model.startsWith("Local", ignoreCase = true)

    private val stateLock = Any()
    private val transcriptLock = Any()

    private var localRecognizer: WhisperRecognizer? = null
    private var isLocalRecognizerInitializing = false
    private var localVoiceSegmenter = LocalVoiceSegmenter(vadSensitivity, vadSilenceFrames)
    private val cloudSilenceSuppressor = CloudSilenceSuppressor(vadSensitivity).apply { isEnabled = isCloudVadEnabled }
    private var localRecognitionInFlight = false
    private var pendingLocalRecognition: FloatArray? = null

    @Volatile
    private var lifecycleGeneration = 0

    override var sourceLanguage: String = "th"
        set(value) {
            if (field != value) {
                field = value
                updateSessionIfConnected()
            }
        }

    private fun updateSessionIfConnected() {
        if (_isConnected.value && !shouldBypassNoiseReduction) {
            webSocket?.let { sendSessionUpdate(it) }
        }
    }

    companion object {
        private const val TAG = "WhisperTranscriber"
        private const val BASE_WS_URL = "wss://api.openai.com/v1/realtime?model="
        private const val WHISPER_SAMPLE_RATE = 16_000
        private const val MAX_PARTIAL_TRANSCRIPT_CHARS = 4_000
        private const val MAX_RECONNECT_ATTEMPTS = 5
        private const val INITIAL_RECONNECT_DELAY_MS = 500L
        private const val MAX_RECONNECT_DELAY_MS = 5_000L
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var webSocket: WebSocket? = null

    private val _isConnected = MutableStateFlow(false)
    override val isConnected = _isConnected.asStateFlow()

    private val _isLocalInitializing = MutableStateFlow(false)
    override val isLocalInitializing = _isLocalInitializing.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    override val partialTranscript = _partialTranscript.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    override val error = _error.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    override val amplitude = _amplitude.asStateFlow()

    override fun start() {
        if (shouldBypassNoiseReduction) {
            startLocal()
        } else {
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
    }

    private fun startLocal() {
        if (localRecognizer == null) {
            if (!isLocalRecognizerInitializing) {
                val generation = synchronized(stateLock) { ++lifecycleGeneration }
                isLocalRecognizerInitializing = true
                _isLocalInitializing.value = true

                val modelType = WhisperModelType.HUGGINGFACE_OPTIMUM

                localRecognizer = WhisperRecognizer(context, modelType, model, object : WhisperRecognizer.InitListener {
                    override fun onInitializationFinished() {
                        if (generation != lifecycleGeneration) return
                        isLocalRecognizerInitializing = false
                        _isLocalInitializing.value = false
                        _isConnected.value = true
                    }

                    override fun onError(reasons: IntArray, value: Long) {
                        if (generation != lifecycleGeneration) return
                        isLocalRecognizerInitializing = false
                        _isLocalInitializing.value = false
                        _error.value = "Local Whisper init failed: ${reasons.joinToString()}"
                    }
                }).apply {
                    addCallback(object : WhisperRecognizer.RecognizerListener {
                        override fun onSpeechRecognizedResult(
                            text: String,
                            languageCode: String,
                            confidenceScore: Double,
                            isFinal: Boolean
                        ) {
                            if (generation != lifecycleGeneration) return
                            val trimmed = text.trim()
                            if (WhisperTranscriptFilter.isUseful(trimmed)) {
                                val formatted = if (trimmed.endsWith(".") || trimmed.endsWith("?") || trimmed.endsWith("!") || trimmed.endsWith(",") || trimmed.endsWith(";") || trimmed.endsWith(":") || trimmed.endsWith("。") || trimmed.endsWith("，")) {
                                    "$trimmed "
                                } else {
                                    "$trimmed. "
                                }
                                appendTranscript(formatted)
                            }
                            onLocalRecognitionFinished(generation)
                        }

                        override fun onError(reasons: IntArray, value: Long) {
                            if (generation != lifecycleGeneration) return
                            Log.e(TAG, "Local recognition error: ${reasons.joinToString()}")
                            onLocalRecognitionFinished(generation)
                        }
                    })
                }
            }
        } else {
            _isConnected.value = true
        }
    }

    private fun connect(generation: Int, attempt: Int) {
        if (generation != lifecycleGeneration || shouldBypassNoiseReduction) return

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
                if (this@LocalWhisperTranscriber.webSocket === webSocket) this@LocalWhisperTranscriber.webSocket = null
                _isConnected.value = false
                _error.value = t.message
                scheduleReconnect(generation, attempt + 1)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (generation != lifecycleGeneration) return
                if (this@LocalWhisperTranscriber.webSocket === webSocket) this@LocalWhisperTranscriber.webSocket = null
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
        if (attempt > MAX_RECONNECT_ATTEMPTS || shouldBypassNoiseReduction) return

        val delayMs = (INITIAL_RECONNECT_DELAY_MS * (1L shl (attempt - 1).coerceAtLeast(0)))
            .coerceAtMost(MAX_RECONNECT_DELAY_MS)

        scope.launch(Dispatchers.IO) {
            delay(delayMs)
            if (generation == lifecycleGeneration && !shouldBypassNoiseReduction && !_isConnected.value && webSocket == null) {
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
            2. If the audio is in English or ANY other language, IGNORE IT. Output absolutely nothing.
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

        if (shouldBypassNoiseReduction) {
            localVoiceSegmenter.appendAudio(pcm, ::enqueueLocalRecognition)
        } else {
            cloudSilenceSuppressor.processAudio(pcm, ::sendRealtimeAudioFrame)
        }
    }

    private fun sendRealtimeAudioFrame(pcm: ByteArray) {
        val socket = webSocket ?: return
        val resampled = AudioConverter.resample48To24(pcm)
        val audio = Base64.encodeToString(resampled, Base64.NO_WRAP)
        val sent = socket.send(JSONObject().put("type", "input_audio_buffer.append").put("audio", audio).toString())
        if (!sent) handleRealtimeSendFailure(socket)
    }

    private fun enqueueLocalRecognition(data: FloatArray) {
        if (data.isEmpty()) return

        val generation = lifecycleGeneration
        var shouldStartNow = false
        synchronized(stateLock) {
            if (localRecognitionInFlight) {
                // Keep only the newest pending segment so local transcription stays realtime.
                pendingLocalRecognition = data
            } else {
                localRecognitionInFlight = true
                shouldStartNow = true
            }
        }

        if (shouldStartNow) dispatchLocalRecognition(data, generation)
    }

    private fun dispatchLocalRecognition(data: FloatArray, generation: Int) {
        val recognizer = localRecognizer
        if (recognizer == null || generation != lifecycleGeneration) {
            onLocalRecognitionFinished(generation)
            return
        }

        try {
            recognizer.recognize(data, sourceLanguage)
            scheduleLocalRecognitionFallback(generation, data.size)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start local recognition", e)
            _error.value = e.message ?: "Local recognition failed"
            onLocalRecognitionFinished(generation)
        }
    }

    private fun scheduleLocalRecognitionFallback(generation: Int, sampleCount: Int) {
        val audioDurationMs = (sampleCount * 1_000L) / WHISPER_SAMPLE_RATE
        val timeoutMs = (audioDurationMs * 2L + 8_000L)
            .coerceAtLeast(10_000L)
            .coerceAtMost(45_000L)

        scope.launch(Dispatchers.IO) {
            delay(timeoutMs)
            if (generation == lifecycleGeneration && localRecognitionInFlight) {
                Log.w(TAG, "Local recognition callback timeout; continuing with pending audio")
                onLocalRecognitionFinished(generation)
            }
        }
    }

    private fun onLocalRecognitionFinished(generation: Int) {
        var next: FloatArray? = null
        synchronized(stateLock) {
            if (generation != lifecycleGeneration) {
                localRecognitionInFlight = false
                pendingLocalRecognition = null
                return
            }

            next = pendingLocalRecognition
            pendingLocalRecognition = null
            localRecognitionInFlight = next != null
        }

        next?.let { dispatchLocalRecognition(it, generation) }
    }

    override fun commitAudio() {
        if (shouldBypassNoiseReduction) {
            localVoiceSegmenter.flush(::enqueueLocalRecognition)
        } else {
            val socket = webSocket ?: return
            val sent = socket.send(JSONObject().put("type", "input_audio_buffer.commit").toString())
            if (!sent) handleRealtimeSendFailure(socket)
        }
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
                    if (WhisperTranscriptFilter.isUseful(delta)) appendTranscript(delta)
                }

                "error" -> _error.value = json.optJSONObject("error")?.optString("message")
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
        _partialTranscript.value = ""
    }

    override fun stop() {
        val socketToClose = webSocket
        synchronized(stateLock) {
            lifecycleGeneration++
            webSocket = null
            localRecognitionInFlight = false
            pendingLocalRecognition = null
            
            // Re-initialize segmenter with new sensitivity if needed
            localVoiceSegmenter.close()
            localVoiceSegmenter = LocalVoiceSegmenter(vadSensitivity, vadSilenceFrames)
        }

        socketToClose?.close(1000, "Stopped")
        _isConnected.value = false

        localVoiceSegmenter.reset()
        cloudSilenceSuppressor.reset()

        closeLocalRecognizer()
        localRecognizer = null
        isLocalRecognizerInitializing = false
        _isLocalInitializing.value = false
    }

    override fun release() {
        stop()
        localVoiceSegmenter.close()
        cloudSilenceSuppressor.close()
    }

    private fun closeLocalRecognizer() {
        val recognizer = localRecognizer ?: return
        runCatching {
            recognizer.javaClass.methods
                .firstOrNull { method ->
                    (method.name == "release" || method.name == "close") && method.parameterTypes.isEmpty()
                }
                ?.invoke(recognizer)
        }.onFailure { e ->
            Log.w(TAG, "Error releasing local Whisper recognizer", e)
        }
    }

}

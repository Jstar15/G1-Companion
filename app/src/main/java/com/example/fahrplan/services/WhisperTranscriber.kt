package com.example.fahrplan.services

import android.content.Context
import android.util.Base64
import android.util.Log
import com.example.fahrplan.BuildConfig
import com.example.fahrplan.translator.AudioConverter
import com.example.fahrplan.translator.WhisperModelType
import com.example.fahrplan.translator.WhisperRecognizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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

class WhisperTranscriber(
    private val scope: CoroutineScope,
    private val context: Context
) {
    var model: String = "gpt-realtime-2.1-mini"
        set(value) {
            if (field != value) {
                val wasLocal = field.startsWith("Local", ignoreCase = true)
                val isLocal = value.startsWith("Local", ignoreCase = true)
                field = value

                // If switching to/from/between local models, or if actively connected to cloud
                if (wasLocal || isLocal || _isConnected.value) {
                    stop()
                    start()
                }
            }
        }

    val shouldBypassNoiseReduction: Boolean
        get() = model.startsWith("Local", ignoreCase = true)

    private var localRecognizer: WhisperRecognizer? = null
    private var isLocalRecognizerInitializing = false
    private var localAudioBuffer = mutableListOf<Float>()
    private var rollingPrefixBuffer = mutableListOf<Float>()
    private val PREFIX_SIZE = 16000 * 1 // 1 second rolling prefix
    private val MAX_BUFFER_SIZE = 16000 * 10 // 10 seconds max
    private var isHearingVoice = false
    private var silenceFrames = 0
    private val SPEECH_THRESHOLD = 0.05f
    private val SILENCE_THRESHOLD = 0.02f
    private val SILENCE_DURATION_FRAMES = 16000 / 1024 * 1 // Approx 1 second of silence

    var sourceLanguage: String = "th"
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
        const val OPENAI_API_KEY = BuildConfig.OPENAI_API_KEY
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var webSocket: WebSocket? = null

    private val _isConnected = MutableStateFlow(false)
    val isConnected = _isConnected.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript = _partialTranscript.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    fun start() {
        if (shouldBypassNoiseReduction) {
            startLocal()
        } else {
            if (_isConnected.value) return
            scope.launch(Dispatchers.IO) {
                try {
                    _error.value = null
                    connect(OPENAI_API_KEY)
                } catch (e: Exception) {
                    _error.value = e.message ?: "Start failed"
                }
            }
        }
    }

    private fun startLocal() {
        if (localRecognizer == null) {
            if (!isLocalRecognizerInitializing) {
                isLocalRecognizerInitializing = true

                // Route to correct local model based on the string set by the UI
                val modelType = if (model.contains("Optimum", ignoreCase = true)) {
                    WhisperModelType.HUGGINGFACE_OPTIMUM
                } else {
                    WhisperModelType.RTRANSLATOR_CUSTOM
                }

                localRecognizer = WhisperRecognizer(context, modelType, object : WhisperRecognizer.InitListener {
                    override fun onInitializationFinished() {
                        isLocalRecognizerInitializing = false
                        _isConnected.value = true
                    }
                    override fun onError(reasons: IntArray, value: Long) {
                        isLocalRecognizerInitializing = false
                        _error.value = "Local Whisper init failed: ${reasons.joinToString()}"
                    }
                }).apply {
                    addCallback(object : WhisperRecognizer.RecognizerListener {
                        override fun onSpeechRecognizedResult(text: String, languageCode: String, confidenceScore: Double, isFinal: Boolean) {
                            if (text.isNotBlank()) {
                                _partialTranscript.value += "$text "
                            }
                        }
                        override fun onError(reasons: IntArray, value: Long) {
                            Log.e(TAG, "Local recognition error: ${reasons.joinToString()}")
                        }
                    })
                }
            }
        } else {
            _isConnected.value = true
        }
    }

    private fun connect(token: String) {
        val request = Request.Builder().url(BASE_WS_URL + model).addHeader("Authorization", "Bearer $token").build()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _isConnected.value = true
                sendSessionUpdate(webSocket)
            }
            override fun onMessage(webSocket: WebSocket, text: String) = handleMessage(text)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _isConnected.value = false
                _error.value = t.message
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _isConnected.value = false
            }
        })
    }

    private fun sendSessionUpdate(socket: WebSocket) {
        // Map the ISO code to the full language name so the AI understands context
        val languageName = when (sourceLanguage.lowercase()) {
            "th" -> "Thai"
            "en" -> "English"
            "de" -> "German"
            "es" -> "Spanish"
            "fr" -> "French"
            "ja" -> "Japanese"
            "zh" -> "Chinese"
            else -> sourceLanguage
        }

        // The exact rules to stop the AI from trying to be a "helpful translator"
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
            .put("audio", JSONObject()
                .put("input", JSONObject()
                    .put("transcription", JSONObject()
                        .put("model", "gpt-realtime-whisper")
                        .put("language", sourceLanguage)
                    )
                )
            )
            .put("output_modalities", JSONArray().apply { put("text") })

        socket.send(JSONObject().put("type", "session.update").put("session", session).toString())
    }

    fun sendAudio(pcm: ByteArray) {
        if (!_isConnected.value || pcm.isEmpty()) return

        if (shouldBypassNoiseReduction) {
            val floats = AudioConverter.pcmToFloat(pcm)
            val maxAmp = floats.maxOfOrNull { kotlin.math.abs(it) } ?: 0f

            if (!isHearingVoice) {
                // Update rolling prefix
                rollingPrefixBuffer.addAll(floats.toList())
                if (rollingPrefixBuffer.size > PREFIX_SIZE) {
                    rollingPrefixBuffer = rollingPrefixBuffer.subList(rollingPrefixBuffer.size - PREFIX_SIZE, rollingPrefixBuffer.size).toMutableList()
                }

                // Check for speech
                if (maxAmp > SPEECH_THRESHOLD) {
                    isHearingVoice = true
                    localAudioBuffer.clear()
                    localAudioBuffer.addAll(rollingPrefixBuffer)
                    silenceFrames = 0
                }
            } else {
                localAudioBuffer.addAll(floats.toList())

                if (maxAmp < SILENCE_THRESHOLD) {
                    silenceFrames++
                } else {
                    silenceFrames = 0
                }

                val shouldTrigger = (silenceFrames >= SILENCE_DURATION_FRAMES && localAudioBuffer.size >= 16000 * 0.5) ||
                        localAudioBuffer.size >= MAX_BUFFER_SIZE

                if (shouldTrigger) {
                    val data = localAudioBuffer.toFloatArray()
                    localAudioBuffer.clear()
                    isHearingVoice = false
                    silenceFrames = 0
                    localRecognizer?.recognize(data, sourceLanguage)
                }
            }
        } else {
            val audio = Base64.encodeToString(pcm, Base64.NO_WRAP)
            webSocket?.send(JSONObject().put("type", "input_audio_buffer.append").put("audio", audio).toString())
        }
    }

    fun commitAudio() {
        if (shouldBypassNoiseReduction) {
            if (localAudioBuffer.isNotEmpty()) {
                val data = localAudioBuffer.toFloatArray()
                localAudioBuffer.clear()
                localRecognizer?.recognize(data, sourceLanguage)
            }
        } else {
            webSocket?.send(JSONObject().put("type", "input_audio_buffer.commit").toString())
        }
    }

    private fun handleMessage(text: String) {
        try {
            val json = JSONObject(text)
            when (json.optString("type")) {
                "conversation.item.input_audio_transcription.delta" -> {
                    val delta = json.optString("delta")
                    if (delta.isNotEmpty()) _partialTranscript.value += delta
                }
                "error" -> _error.value = json.optJSONObject("error")?.optString("message")
            }
        } catch (e: Exception) { Log.e(TAG, "Parse error", e) }
    }

    fun updateLiveText(newText: String) {
        _partialTranscript.value = newText
    }

    fun clearLive() {
        _partialTranscript.value = ""
    }

    fun stop() {
        webSocket?.close(1000, "Stopped")
        webSocket = null
        _isConnected.value = false

        // Ensure localRecognizer is cleared so it re-initializes cleanly if the user switches model architecture.
        localRecognizer = null
        isLocalRecognizerInitializing = false
    }

    fun release() = stop()
}
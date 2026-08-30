package com.example.fahrplan.engine

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.example.fahrplan.utils.WhisperTranscriptFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

class NativeSpeechTranscriber(
    private val scope: CoroutineScope,
    private val context: Context
) : TranscriberEngine {

    companion object {
        private const val TAG = "NativeSpeechTranscribe"
        private const val SAMPLE_RATE = 48_000
        private const val MAX_PARTIAL_TRANSCRIPT_CHARS = 4_000
    }

    override var apiKey: String = ""
    override var vadSensitivity: String = "NORMAL"
    override var isCloudVadEnabled: Boolean = true
    override var model: String = "Native (Android)"
    override var vadSilenceFrames: Int = 45
    override var onFinalPhrase: ((String) -> Unit)? = null

    override var sourceLanguage: String = "th"
        set(value) {
            if (field != value) {
                field = value
                if (_isConnected.value) {
                    restartListening()
                }
            }
        }

    override val shouldBypassNoiseReduction: Boolean
        get() = true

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
    @Volatile private var smoothedAmplitude = 0f

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    @Volatile private var isListening = false

    @Volatile private var audioTrack: AudioTrack? = null
    private var audioManager: AudioManager? = null

    private val transcriptLock = Any()
    @Volatile private var committedPrefix = ""

    init {
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    private fun mapToBcp47(langCode: String): String {
        val code = langCode.lowercase().take(2)
        return when (code) {
            "ar" -> "ar-SA"
            "bn" -> "bn-IN"
            "my" -> "my-MM"
            "zh" -> "zh-CN"
            "cs" -> "cs-CZ"
            "da" -> "da-DK"
            "nl" -> "nl-NL"
            "en" -> "en-US"
            "fi" -> "fi-FI"
            "fr" -> "fr-FR"
            "de" -> "de-DE"
            "el" -> "el-GR"
            "gu" -> "gu-IN"
            "he" -> "he-IL"
            "hi" -> "hi-IN"
            "hu" -> "hu-HU"
            "id" -> "id-ID"
            "it" -> "it-IT"
            "ja" -> "ja-JP"
            "kn" -> "kn-IN"
            "km" -> "km-KH"
            "ko" -> "ko-KR"
            "lo" -> "lo-LA"
            "ms" -> "ms-MY"
            "ml" -> "ml-IN"
            "mr" -> "mr-IN"
            "ne" -> "ne-NP"
            "no" -> "no-NO"
            "pa" -> "pa-IN"
            "pl" -> "pl-PL"
            "pt" -> "pt-BR"
            "ro" -> "ro-RO"
            "ru" -> "ru-RU"
            "es" -> "es-ES"
            "sv" -> "sv-SE"
            "tl" -> "tl-PH"
            "ta" -> "ta-IN"
            "te" -> "te-IN"
            "th" -> "th-TH"
            "tr" -> "tr-TR"
            "uk" -> "uk-UA"
            "ur" -> "ur-PK"
            "vi" -> "vi-VN"
            else -> Locale.forLanguageTag(langCode).toLanguageTag().ifEmpty { langCode }
        }
    }

    private fun muteSystemChimes(mute: Boolean) {
        try {
            val am = audioManager ?: return
            val streams = intArrayOf(
                AudioManager.STREAM_SYSTEM,
                AudioManager.STREAM_NOTIFICATION,
                AudioManager.STREAM_ALARM,
                AudioManager.STREAM_RING
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val flag = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
                for (stream in streams) {
                    am.adjustStreamVolume(stream, flag, 0)
                }
            } else {
                @Suppress("DEPRECATION")
                for (stream in streams) {
                    am.setStreamMute(stream, mute)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to toggle system sound mute", e)
        }
    }

    override fun start() {
        mainHandler.post {
            if (isListening) return@post

            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                _error.value = "Native Speech Recognition is not available on this device."
                Log.e(TAG, "SpeechRecognizer not available")
                return@post
            }

            try {
                muteSystemChimes(true)
                initSpeechRecognizer()
                initAudioTrack()
                isListening = true
                _isConnected.value = true
                _error.value = null

                startListeningIntent()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start NativeSpeechTranscriber", e)
                _error.value = "Failed to start native speech recognizer: ${e.message}"
                stopInternal()
            }
        }
    }

    private fun initSpeechRecognizer() {
        destroySpeechRecognizer()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context)
        speechRecognizer?.setRecognitionListener(createRecognitionListener())
    }

    private fun startListeningIntent() {
        val recognizer = speechRecognizer ?: return
        val bcp47 = mapToBcp47(sourceLanguage)
        synchronized(transcriptLock) {
            committedPrefix = ""
        }
        smoothedAmplitude = 0f
        _amplitude.value = 0f

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, bcp47)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, bcp47)
            putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", arrayOf(bcp47))
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 30_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3_000L)
            putExtra("android.speech.extra.DICTATION_MODE", true)
            putExtra("android.speech.extra.SILENT_MODE", true)
        }

        recognizer.startListening(intent)
        Log.i(TAG, "Native SpeechRecognizer started listening with language $bcp47")
    }

    private fun createRecognitionListener(): RecognitionListener {
        return object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                Log.d(TAG, "onReadyForSpeech")
            }

            override fun onBeginningOfSpeech() {
                Log.d(TAG, "onBeginningOfSpeech")
            }

            override fun onRmsChanged(rmsdB: Float) {
                val norm = ((rmsdB + 2f) / 10f).coerceIn(0f, 1f)
                val alpha = 0.25f
                smoothedAmplitude = alpha * norm + (1f - alpha) * smoothedAmplitude
                _amplitude.value = smoothedAmplitude
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                Log.d(TAG, "onEndOfSpeech")
            }

            override fun onError(error: Int) {
                Log.w(TAG, "SpeechRecognizer error code: $error")
                if (isListening) {
                    mainHandler.postDelayed({
                        if (isListening) {
                            try {
                                startListeningIntent()
                            } catch (e: Exception) {
                                Log.e(TAG, "Error restarting SpeechRecognizer", e)
                            }
                        }
                    }, 100)
                }
            }

            override fun onResults(results: Bundle?) {
                handleSpeechResults(results, isFinal = true)
                if (isListening) {
                    mainHandler.postDelayed({
                        if (isListening) {
                            try {
                                startListeningIntent()
                            } catch (e: Exception) {
                                Log.e(TAG, "Error restarting SpeechRecognizer after results", e)
                            }
                        }
                    }, 100)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                handleSpeechResults(partialResults, isFinal = false)
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        }
    }

    private fun stripCommittedPrefix(rawText: String, prefix: String): String {
        if (prefix.isEmpty()) return rawText
        val trimmedPrefix = prefix.trim()
        val trimmedRaw = rawText.trim()

        if (trimmedRaw.startsWith(trimmedPrefix, ignoreCase = true)) {
            return trimmedRaw.substring(trimmedPrefix.length).trimStart()
        }

        // Fuzzy match: if recognizer tweaked punctuation or casing
        var current = trimmedPrefix
        while (current.contains(" ")) {
            current = current.substring(current.indexOf(' ') + 1).trim()
            if (current.isNotEmpty() && trimmedRaw.startsWith(current, ignoreCase = true)) {
                return trimmedRaw.substring(current.length).trimStart()
            }
        }
        return rawText
    }

    private fun handleSpeechResults(bundle: Bundle?, isFinal: Boolean) {
        val matches = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        if (!matches.isNullOrEmpty()) {
            val text = matches[0].trim()
            if (text.isNotEmpty() && WhisperTranscriptFilter.isUseful(text)) {
                synchronized(transcriptLock) {
                    val uncommitted = stripCommittedPrefix(text, committedPrefix)
                    if (isFinal) {
                        _partialTranscript.value = WhisperTranscriptFilter.trimToMaxLength(
                            uncommitted,
                            MAX_PARTIAL_TRANSCRIPT_CHARS
                        )
                        committedPrefix = ""
                    } else {
                        _partialTranscript.value = WhisperTranscriptFilter.trimToMaxLength(
                            uncommitted,
                            MAX_PARTIAL_TRANSCRIPT_CHARS
                        )
                    }
                }
            }
        }
    }

    private fun initAudioTrack() {
        try {
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val bufferSize = if (minBuf > 0) minBuf * 2 else 8192

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            track.play()
            audioTrack = track
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack initialization failed for G1 glasses audio routing", e)
        }
    }

    override fun sendAudio(pcm: ByteArray) {
        if (!isListening || pcm.isEmpty()) return
        audioTrack?.let { track ->
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    track.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
                } else {
                    track.write(pcm, 0, pcm.size)
                }
            } catch (e: Exception) {
                Log.e(TAG, "AudioTrack write error", e)
            }
        }
    }

    override fun commitAudio() {}

    override fun updateLiveText(newText: String) {
        synchronized(transcriptLock) {
            val currentUncommitted = _partialTranscript.value.trim()
            val trimmedNew = newText.trim()

            if (currentUncommitted.isNotEmpty() && currentUncommitted != trimmedNew) {
                val committedChunk = if (trimmedNew.isEmpty()) {
                    currentUncommitted
                } else if (currentUncommitted.endsWith(trimmedNew, ignoreCase = true)) {
                    currentUncommitted.substring(0, currentUncommitted.length - trimmedNew.length).trim()
                } else {
                    currentUncommitted
                }

                if (committedChunk.isNotEmpty()) {
                    committedPrefix = if (committedPrefix.isEmpty()) {
                        committedChunk
                    } else {
                        "$committedPrefix $committedChunk"
                    }
                }
            }

            _partialTranscript.value = WhisperTranscriptFilter.trimToMaxLength(
                trimmedNew,
                MAX_PARTIAL_TRANSCRIPT_CHARS
            )
        }
    }

    override fun clearLive() {
        synchronized(transcriptLock) {
            committedPrefix = ""
            _partialTranscript.value = ""
        }
    }

    private fun restartListening() {
        mainHandler.post {
            if (isListening) {
                speechRecognizer?.let { runCatching { it.cancel() } }
                startListeningIntent()
            }
        }
    }

    private fun destroySpeechRecognizer() {
        speechRecognizer?.let { recognizer ->
            runCatching { recognizer.cancel() }
            runCatching { recognizer.destroy() }
        }
        speechRecognizer = null
    }

    private fun stopInternal() {
        isListening = false
        _isConnected.value = false
        destroySpeechRecognizer()

        mainHandler.postDelayed({
            muteSystemChimes(false)
        }, 500)

        audioTrack?.let { track ->
            runCatching { track.stop() }
            runCatching { track.release() }
        }
        audioTrack = null
    }

    override fun stop() {
        mainHandler.post {
            stopInternal()
        }
    }

    override fun release() {
        stop()
    }
}

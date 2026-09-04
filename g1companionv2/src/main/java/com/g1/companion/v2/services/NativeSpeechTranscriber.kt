package com.g1.companion.v2.services

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.g1.companion.v2.dto.Speech
import com.g1.companion.v2.interfaces.TranscriberService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NativeSpeechTranscriber(
    private val context: Context,
    private val scope: CoroutineScope,
    var onSpeechFinalized: ((Speech) -> Unit)? = null
) : TranscriberService {

    private var speechRecognizer: SpeechRecognizer? = null
    private var activeLanguageCode: String = "en-US"

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private var isListening = false
    private var lastEmittedSpeech: Speech? = null

    init {
        scope.launch(Dispatchers.Main) {
            initRecognizer()
        }
    }

    private fun initRecognizer() {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                setRecognitionListener(createListener())
            }
        } else {
            _lastError.value = "Android Native SpeechRecognizer is not available on this device"
        }
    }

    private fun createListener() = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            _lastError.value = null
        }

        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}

        override fun onError(error: Int) {
            val errorMsg = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH -> "No speech detected"
                SpeechRecognizer.ERROR_NETWORK -> "Network error during speech recognition"
                SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
                SpeechRecognizer.ERROR_SERVER -> "Server error"
                else -> "SpeechRecognizer error code: $error"
            }
            Log.w("NativeSpeechTranscribe", "Recognizer error $error: $errorMsg")
            if (error != SpeechRecognizer.ERROR_NO_MATCH) {
                _lastError.value = errorMsg
            }
            if (isListening) {
                restartListening()
            }
        }

        override fun onResults(results: Bundle?) {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val text = matches?.firstOrNull().orEmpty().trim()
            if (text.isNotBlank()) {
                val speech = Speech(text = text)
                lastEmittedSpeech = speech
                _partialTranscript.value = ""
                onSpeechFinalized?.invoke(speech)
            }
            if (isListening) {
                restartListening()
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val text = matches?.firstOrNull().orEmpty()
            if (text.isNotBlank()) {
                _partialTranscript.value = text
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    fun startContinuousListening(languageCode: String) {
        this.activeLanguageCode = languageCode
        isListening = true
        scope.launch(Dispatchers.Main) {
            restartListening()
        }
    }

    fun stopContinuousListening() {
        isListening = false
        scope.launch(Dispatchers.Main) {
            runCatching { speechRecognizer?.stopListening() }
        }
    }

    private fun restartListening() {
        scope.launch(Dispatchers.Main) {
            if (!isListening) return@launch
            val recognizer = speechRecognizer ?: run {
                initRecognizer()
                speechRecognizer ?: return@launch
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, activeLanguageCode)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }

            runCatching {
                recognizer.cancel()
                recognizer.startListening(intent)
            }.onFailure { err ->
                _lastError.value = "Failed to start listening: ${err.localizedMessage}"
            }
        }
    }

    override suspend fun transcribe(
        pcmBytes: ByteArray,
        sampleRate: Int,
        languageCode: String
    ): Result<Speech> = withContext(Dispatchers.Main) {
        val speech = lastEmittedSpeech
        if (speech != null) {
            lastEmittedSpeech = null
            Result.success(speech)
        } else {
            val currentPartial = _partialTranscript.value
            if (currentPartial.isNotBlank()) {
                Result.success(Speech(text = currentPartial))
            } else {
                Result.failure(NoSuchElementException("No active speech segment"))
            }
        }
    }
}

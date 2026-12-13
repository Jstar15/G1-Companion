package com.jstar.g1companion.utils

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

import com.jstar.g1companion.translator.NllbMapping

class TtsManager(
    context: Context
) : TextToSpeech.OnInitListener {

    enum class AudioOutputTarget {
        SPEAKER,
        HEADPHONES
    }

    private var tts: TextToSpeech? = null
    private var isInitialized = false
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking = _isSpeaking.asStateFlow()

    private val _outputTarget = MutableStateFlow(AudioOutputTarget.SPEAKER)
    val outputTarget = _outputTarget.asStateFlow()

    private var onDoneCallback: (() -> Unit)? = null
    private var onStartCallback: (() -> Unit)? = null

    init {
        tts = TextToSpeech(context.applicationContext, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isInitialized = true
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    _isSpeaking.value = true
                    onStartCallback?.invoke()
                }

                override fun onDone(utteranceId: String?) {
                    onDoneCallback?.invoke()
                    // 800ms post-TTS cooldown to prevent room reverb/echo from re-triggering mic
                    CoroutineScope(Dispatchers.Default).launch {
                        delay(800L)
                        _isSpeaking.value = false
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    CoroutineScope(Dispatchers.Default).launch {
                        delay(400L)
                        _isSpeaking.value = false
                    }
                    Log.e("TtsManager", "TTS error for utterance $utteranceId")
                }
            })
            Log.d("TtsManager", "TTS Engine initialized successfully")
        } else {
            Log.e("TtsManager", "Failed to initialize TTS Engine")
        }
    }

    fun setOutputTarget(target: AudioOutputTarget) {
        _outputTarget.value = target
        try {
            if (target == AudioOutputTarget.SPEAKER) {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    audioManager.clearCommunicationDevice()
                }
            } else {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = false
            }
        } catch (e: Exception) {
            Log.e("TtsManager", "Error setting audio output route", e)
        }
    }

    fun speak(
        text: String,
        languageCode: String,
        onStart: (() -> Unit)? = null,
        onDone: (() -> Unit)? = null
    ) {
        if (!isInitialized || tts == null) {
            Log.w("TtsManager", "TTS not initialized yet")
            return
        }

        stop()
        _isSpeaking.value = true

        onStartCallback = onStart
        onDoneCallback = onDone

        val tag = languageCode.replace("_", "-")
        var locale = Locale.forLanguageTag(tag)
        var result = tts?.setLanguage(locale)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            val iso2 = NllbMapping.getIso2Code(languageCode)
            if (iso2 != null) {
                locale = Locale(iso2)
                result = tts?.setLanguage(locale)
            }
        }
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            Log.w("TtsManager", "Language $languageCode ($tag) is not supported for TTS")
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(if (_outputTarget.value == AudioOutputTarget.SPEAKER) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        tts?.setAudioAttributes(audioAttributes)

        val utteranceId = "walkie_talkie_${System.currentTimeMillis()}"
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
    }

    fun stop() {
        if (isInitialized && tts?.isSpeaking == true) {
            tts?.stop()
        }
        _isSpeaking.value = false
    }

    fun release() {
        stop()
        tts?.shutdown()
        tts = null
        isInitialized = false
    }
}

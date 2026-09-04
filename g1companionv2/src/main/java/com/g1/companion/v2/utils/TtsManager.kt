package com.g1.companion.v2.utils

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale

class TtsManager(context: Context) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)
    private var isInitialized = false

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isInitialized = true
            tts?.language = Locale.US
        } else {
            Log.e("TtsManager", "TextToSpeech initialization failed")
        }
    }

    fun speak(text: String, languageIso: String = "en", speed: Float = 1.0f) {
        if (!isInitialized || text.isBlank()) return
        tts?.setSpeechRate(speed)
        val locale = Locale(languageIso)
        runCatching { tts?.language = locale }
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "G1_TTS_ID_${System.currentTimeMillis()}")
    }

    fun stop() {
        tts?.stop()
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        isInitialized = false
    }
}

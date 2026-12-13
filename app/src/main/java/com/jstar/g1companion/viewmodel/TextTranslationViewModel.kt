package com.jstar.g1companion.viewmodel

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.jstar.g1companion.translator.CustomLocale
import com.jstar.g1companion.translator.Translator
import com.jstar.g1companion.utils.TtsManager

class TextTranslationViewModel(application: Application) : AndroidViewModel(application) {
    var inputText by mutableStateOf("")
    var outputText by mutableStateOf("")
    var isTranslating by mutableStateOf(false)
    var isInitialized by mutableStateOf(false)
    /** True until the local model either loads or reports why it could not. */
    var isLoadingModel by mutableStateOf(true)
    var errorMessage by mutableStateOf<String?>(null)

    var sourceLanguage by mutableStateOf(CustomLocale("eng_Latn"))
    var targetLanguage by mutableStateOf(CustomLocale("spa_Latn"))

    private var translator: Translator? = null
    val ttsManager = TtsManager(application)
    val isSpeaking = ttsManager.isSpeaking

    init {
        translator = Translator(application, Translator.NLLB_CACHE, object : Translator.InitListener {
            override fun onInitializationFinished() {
                isInitialized = true
                isLoadingModel = false
            }

            override fun onError(reasons: IntArray, value: Long) {
                isLoadingModel = false
                // `value` is the number of model files the translator could not find. Showing the raw
                // code ("Initialization error: 100") left the user staring at "Loading the offline
                // model…" forever with no idea that a ~1 GB download was missing.
                errorMessage = if (value > 0L) {
                    "Local translation model not installed ($value file(s) missing). " +
                        "Download it in Settings \u2192 Speech Models, or switch the engine in " +
                        "Settings \u2192 Translate."
                } else {
                    "Local translation model failed to load. Open Settings \u2192 Speech Models to " +
                        "re-download it, or switch the engine in Settings \u2192 Translate."
                }
            }
        })
    }

    fun translate() {
        val text = inputText.trim()
        if (text.isEmpty() || !isInitialized) return

        isTranslating = true
        errorMessage = null
        
        translator?.translate(text, sourceLanguage, targetLanguage, object : Translator.TranslateListener {
            override fun onTranslatedText(textToTranslate: String, translatedText: String, isFinal: Boolean) {
                outputText = translatedText
                if (isFinal) {
                    isTranslating = false
                }
            }

            override fun onFailure(reasons: IntArray, value: Long) {
                errorMessage = "Translation failed: ${reasons.joinToString()}"
                isTranslating = false
            }
        })
    }

    fun speakOutputText() {
        val textToSpeak = outputText.trim()
        if (textToSpeak.isEmpty()) return

        if (ttsManager.isSpeaking.value) {
            ttsManager.stop()
        } else {
            ttsManager.setOutputTarget(TtsManager.AudioOutputTarget.SPEAKER)
            ttsManager.speak(textToSpeak, targetLanguage.code)
        }
    }

    fun swapLanguages() {
        val temp = sourceLanguage
        sourceLanguage = targetLanguage
        targetLanguage = temp
        if (outputText.isNotEmpty()) {
            inputText = outputText
            outputText = ""
        }
    }

    override fun onCleared() {
        super.onCleared()
        ttsManager.release()
    }
}

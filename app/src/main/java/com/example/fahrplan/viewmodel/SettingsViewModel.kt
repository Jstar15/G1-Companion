package com.example.fahrplan.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import com.example.fahrplan.BuildConfig
import com.example.fahrplan.manager.MicLoopbackManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("g1_settings", Context.MODE_PRIVATE)

    private val _sourceLanguage = MutableStateFlow(prefs.getString("source_lang", "th") ?: "th")
    val sourceLanguage = _sourceLanguage.asStateFlow()

    private val _targetLanguage = MutableStateFlow(prefs.getString("target_lang", "en") ?: "en")
    val targetLanguage = _targetLanguage.asStateFlow()

    private val _streamToGlasses = MutableStateFlow(prefs.getBoolean("stream_to_glasses", true))
    val streamToGlasses = _streamToGlasses.asStateFlow()

    private val _isNoiseReductionEnabled = MutableStateFlow(prefs.getBoolean("noise_reduction", true))
    val isNoiseReductionEnabled = _isNoiseReductionEnabled.asStateFlow()

    private val _whisperModel = MutableStateFlow(prefs.getString("whisper_model", "gpt-realtime-2.1-mini") ?: "gpt-realtime-2.1-mini")
    val whisperModel = _whisperModel.asStateFlow()

    private val _translateModel = MutableStateFlow(prefs.getString("translate_model", "gpt-4o-mini") ?: "gpt-4o-mini")
    val translateModel = _translateModel.asStateFlow()

    private val _audioSource = MutableStateFlow(
        MicLoopbackManager.AudioSource.valueOf(prefs.getString("audio_source", "PHONE") ?: "PHONE")
    )
    val audioSource = _audioSource.asStateFlow()

    private val _liveTranslationSource = MutableStateFlow(
        MicLoopbackManager.AudioSource.valueOf(prefs.getString("live_translation_source", "PHONE") ?: "PHONE")
    )
    val liveTranslationSource = _liveTranslationSource.asStateFlow()

    private val _audioGain = MutableStateFlow(prefs.getFloat("audio_gain", 2.0f))
    val audioGain = _audioGain.asStateFlow()

    private val _apiKey = MutableStateFlow(prefs.getString("api_key", BuildConfig.OPENAI_API_KEY) ?: BuildConfig.OPENAI_API_KEY)
    val apiKey = _apiKey.asStateFlow()

    val whisperModelOptions = listOf("gpt-realtime-2.1-mini", "gpt-realtime", "gpt-realtime-1.5", "gpt-realtime-mini", "Local Thai (INT8)", "Local ONNX (Optimum)")
    val translateModelOptions = listOf("gpt-4o-mini", "gpt-4o", "Local ONNX")

    val supportedLanguages = mapOf(
        "English" to "en", "Spanish" to "es", "German" to "de", "French" to "fr",
        "Italian" to "it", "Chinese" to "zh", "Japanese" to "ja", "Korean" to "ko", "Thai" to "th"
    )

    fun setSourceLanguage(code: String) { 
        _sourceLanguage.value = code 
        prefs.edit().putString("source_lang", code).apply()
    }
    fun setTargetLanguage(code: String) { 
        _targetLanguage.value = code 
        prefs.edit().putString("target_lang", code).apply()
    }
    fun setStreamToGlasses(enabled: Boolean) { 
        _streamToGlasses.value = enabled 
        prefs.edit().putBoolean("stream_to_glasses", enabled).apply()
    }
    fun setNoiseReductionEnabled(enabled: Boolean) { 
        _isNoiseReductionEnabled.value = enabled 
        prefs.edit().putBoolean("noise_reduction", enabled).apply()
    }
    fun setWhisperModel(model: String) { 
        _whisperModel.value = model 
        prefs.edit().putString("whisper_model", model).apply()
    }
    fun setTranslateModel(model: String) { 
        _translateModel.value = model 
        prefs.edit().putString("translate_model", model).apply()
    }
    fun setAudioSource(source: MicLoopbackManager.AudioSource) { 
        _audioSource.value = source 
        prefs.edit().putString("audio_source", source.name).apply()
    }
    fun setLiveTranslationSource(source: MicLoopbackManager.AudioSource) { 
        _liveTranslationSource.value = source 
        prefs.edit().putString("live_translation_source", source.name).apply()
    }
    fun setAudioGain(gain: Float) { 
        _audioGain.value = gain 
        prefs.edit().putFloat("audio_gain", gain).apply()
    }
    fun setApiKey(key: String) {
        _apiKey.value = key
        prefs.edit().putString("api_key", key).apply()
    }
}

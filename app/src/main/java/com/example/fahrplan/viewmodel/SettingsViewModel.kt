package com.example.fahrplan.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fahrplan.BuildConfig
import com.example.fahrplan.manager.MicLoopbackManager
import com.example.fahrplan.repository.G1Repository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

class SettingsViewModel(
    application: Application,
    private val repository: G1Repository
) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("g1_settings", Context.MODE_PRIVATE)

    private val _sourceLanguage = MutableStateFlow(prefs.getString("source_lang", "th") ?: "th")
    val sourceLanguage = _sourceLanguage.asStateFlow()

    private val _targetLanguage = MutableStateFlow(prefs.getString("target_lang", "en") ?: "en")
    val targetLanguage = _targetLanguage.asStateFlow()

    private val _streamToGlasses = MutableStateFlow(prefs.getBoolean("stream_to_glasses", true))
    val streamToGlasses = _streamToGlasses.asStateFlow()

    private val _isRNNoiseEnabled = MutableStateFlow(prefs.getBoolean("rn_noise", true))
    val isRNNoiseEnabled = _isRNNoiseEnabled.asStateFlow()

    private val _isDeepFilterEnabled = MutableStateFlow(prefs.getBoolean("deep_filter", false))
    val isDeepFilterEnabled = _isDeepFilterEnabled.asStateFlow()

    private val _whisperModel = MutableStateFlow(prefs.getString("whisper_model", "gpt-realtime-2.1-mini") ?: "gpt-realtime-2.1-mini")
    val whisperModel = _whisperModel.asStateFlow()

    private val _translateModel = MutableStateFlow(prefs.getString("translate_model", "gpt-4o-mini") ?: "gpt-4o-mini")
    val translateModel = _translateModel.asStateFlow()

    private val _audioSource = MutableStateFlow(MicLoopbackManager.AudioSource.PHONE)
    val audioSource = _audioSource.asStateFlow()

    private val _liveTranslationSource = MutableStateFlow(MicLoopbackManager.AudioSource.PHONE)
    val liveTranslationSource = _liveTranslationSource.asStateFlow()

    private val _audioGain = MutableStateFlow(prefs.getFloat("audio_gain", 1.0f))
    val audioGain = _audioGain.asStateFlow()

    private val _apiKey = MutableStateFlow(prefs.getString("api_key", BuildConfig.OPENAI_API_KEY) ?: BuildConfig.OPENAI_API_KEY)
    val apiKey = _apiKey.asStateFlow()

    val whisperModelOptions = listOf("gpt-realtime-2.1-mini", "gpt-realtime", "gpt-realtime-1.5", "gpt-realtime-mini", "Local Thai (INT8)", "Local ONNX (Optimum)")
    val translateModelOptions = listOf("gpt-4o-mini", "gpt-4o", "Local ONNX")

    val supportedLanguages = mapOf(
        "English" to "en", "Spanish" to "es", "German" to "de", "French" to "fr",
        "Italian" to "it", "Chinese" to "zh", "Japanese" to "ja", "Korean" to "ko", "Thai" to "th"
    )

    init {
        // Force fallback to PHONE if glasses disconnect
        repository.isConnected.onEach { connected ->
            if (!connected) {
                if (_audioSource.value == MicLoopbackManager.AudioSource.GLASSES) {
                    _audioSource.value = MicLoopbackManager.AudioSource.PHONE
                }
                if (_liveTranslationSource.value == MicLoopbackManager.AudioSource.GLASSES) {
                    _liveTranslationSource.value = MicLoopbackManager.AudioSource.PHONE
                }
            }
        }.launchIn(viewModelScope)
    }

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
    fun setRNNoiseEnabled(enabled: Boolean) { 
        _isRNNoiseEnabled.value = enabled 
        prefs.edit().putBoolean("rn_noise", enabled).apply()
    }
    fun setDeepFilterEnabled(enabled: Boolean) { 
        _isDeepFilterEnabled.value = enabled 
        prefs.edit().putBoolean("deep_filter", enabled).apply()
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
    }
    fun setLiveTranslationSource(source: MicLoopbackManager.AudioSource) { 
        _liveTranslationSource.value = source 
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

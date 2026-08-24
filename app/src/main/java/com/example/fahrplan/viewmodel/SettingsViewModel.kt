package com.example.fahrplan.viewmodel

import androidx.lifecycle.ViewModel
import com.example.fahrplan.manager.MicLoopbackManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsViewModel : ViewModel() {
    private val _sourceLanguage = MutableStateFlow("th")
    val sourceLanguage = _sourceLanguage.asStateFlow()

    private val _targetLanguage = MutableStateFlow("en")
    val targetLanguage = _targetLanguage.asStateFlow()

    private val _streamToGlasses = MutableStateFlow(true)
    val streamToGlasses = _streamToGlasses.asStateFlow()

    private val _isNoiseReductionEnabled = MutableStateFlow(true)
    val isNoiseReductionEnabled = _isNoiseReductionEnabled.asStateFlow()

    private val _whisperModel = MutableStateFlow("gpt-realtime-2.1-mini")
    val whisperModel = _whisperModel.asStateFlow()

    private val _translateModel = MutableStateFlow("gpt-4o-mini")
    val translateModel = _translateModel.asStateFlow()

    private val _audioSource = MutableStateFlow(MicLoopbackManager.AudioSource.PHONE)
    val audioSource = _audioSource.asStateFlow()

    private val _liveTranslationSource = MutableStateFlow(MicLoopbackManager.AudioSource.PHONE)
    val liveTranslationSource = _liveTranslationSource.asStateFlow()

    val whisperModelOptions = listOf("gpt-realtime-2.1-mini", "gpt-realtime", "gpt-realtime-1.5", "gpt-realtime-mini", "Local ONNX (Optimum)", "Local ONNX (Custom)")
    val translateModelOptions = listOf("gpt-4o-mini", "gpt-4o", "Local ONNX")

    val supportedLanguages = mapOf(
        "English" to "en", "Spanish" to "es", "German" to "de", "French" to "fr",
        "Italian" to "it", "Chinese" to "zh", "Japanese" to "ja", "Korean" to "ko", "Thai" to "th"
    )

    fun setSourceLanguage(code: String) { _sourceLanguage.value = code }
    fun setTargetLanguage(code: String) { _targetLanguage.value = code }
    fun setStreamToGlasses(enabled: Boolean) { _streamToGlasses.value = enabled }
    fun setNoiseReductionEnabled(enabled: Boolean) { _isNoiseReductionEnabled.value = enabled }
    fun setWhisperModel(model: String) { _whisperModel.value = model }
    fun setTranslateModel(model: String) { _translateModel.value = model }
    fun setAudioSource(source: MicLoopbackManager.AudioSource) { _audioSource.value = source }
    fun setLiveTranslationSource(source: MicLoopbackManager.AudioSource) { _liveTranslationSource.value = source }
}
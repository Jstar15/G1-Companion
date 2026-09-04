package com.g1.companion.v2.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.g1.companion.v2.buffers.SubtitleBuffer
import com.g1.companion.v2.config.AppConfiguration
import com.g1.companion.v2.config.ConfigurationRepository
import com.g1.companion.v2.core.G1
import com.g1.companion.v2.core.G1Event
import com.g1.companion.v2.core.G1Repository
import com.g1.companion.v2.display.G1GlassesRenderer
import com.g1.companion.v2.dto.Subtitle
import com.g1.companion.v2.enums.AudioSourceType
import com.g1.companion.v2.enums.Language
import com.g1.companion.v2.factory.TranscriberFactory
import com.g1.companion.v2.factory.TranslatorFactory
import com.g1.companion.v2.listeners.SpeechMonitor
import com.g1.companion.v2.processors.TranscriptionProcessor
import com.g1.companion.v2.processors.SubtitleProcessor
import com.g1.companion.v2.services.NativeSpeechTranscriber
import com.g1.companion.v2.shared.SharedAudioCapture
import com.g1.companion.v2.sources.G1GlassesMicCapture
import com.g1.companion.v2.sources.PhoneMicCapture
import com.g1.companion.v2.utils.AudioRecorder
import com.g1.companion.v2.utils.TtsManager
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class TranslationViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = ConfigurationRepository.getInstance(application)
    val config: StateFlow<AppConfiguration> = repository.configFlow

    private val g1Repository = G1Repository.getInstance(application)
    val isConnected: StateFlow<Boolean> = g1Repository.isConnected
    val isConnecting: StateFlow<Boolean> = g1Repository.isConnecting
    val glassesState: StateFlow<G1.State?> = g1Repository.glassesState

    private val sharedAudioCapture = SharedAudioCapture()
    val amplitude: StateFlow<Float> = sharedAudioCapture.amplitudeState

    private val phoneMicCapture = PhoneMicCapture()
    private val glassesMicCapture = G1GlassesMicCapture(g1Repository)

    private val audioRecorder = AudioRecorder(application)
    val isRecordingAudio = audioRecorder.isRecordingState

    private val ttsManager = TtsManager(application)
    private val glassesRenderer = G1GlassesRenderer(g1Repository.displayManager)

    private val subtitleProcessor = SubtitleProcessor(
        translatorService = TranslatorFactory.create(config.value, application),
        glassesRenderer = glassesRenderer,
        ttsManager = ttsManager
    )

    private val nativeSpeechTranscriber = NativeSpeechTranscriber(application, viewModelScope) { speech ->
        subtitleProcessor.processSpeech(speech)
    }
    val partialTranscript: StateFlow<String> = nativeSpeechTranscriber.partialTranscript
    val errorMessage: StateFlow<String?> = nativeSpeechTranscriber.lastError

    private val transcriptionProcessor = TranscriptionProcessor(
        transcriberService = TranscriberFactory.create(config.value, application),
        subtitleProcessor = subtitleProcessor
    )

    private val speechMonitor = SpeechMonitor(
        sharedCapture = sharedAudioCapture,
        transcriptionProcessor = transcriptionProcessor
    )

    val subtitlesState: StateFlow<List<Subtitle>> = SubtitleBuffer.instance.subtitlesState

    @Volatile private var isCurrentlyListening = false

    init {
        sharedAudioCapture.addListener(audioRecorder)
        updateSource(config.value.audioSource)

        viewModelScope.launch {
            config.collect { newConfig ->
                sharedAudioCapture.audioGain = newConfig.activeAudioGain
                updateSourceInternal(newConfig.audioSource)
                transcriptionProcessor.setTranscriberService(
                    TranscriberFactory.create(newConfig, getApplication())
                )
                subtitleProcessor.setTranslatorService(
                    TranslatorFactory.create(newConfig, getApplication())
                )
                subtitleProcessor.updateLanguages(
                    newConfig.translateSourceLanguageCode,
                    newConfig.translateDestinationLanguageCode,
                    newConfig.translationEnabled
                )
            }
        }

        viewModelScope.launch {
            isConnected.collect { connected ->
                if (connected) {
                    g1Repository.getDeviceEventsFlow()?.collect { event ->
                        when (event) {
                            is G1Event.HeadUp, is G1Event.OpenDashboard, is G1Event.TranslateTranscribeDoubleTap -> {
                                updateSource(AudioSourceType.G1_GLASSES_MIC)
                                toggleListening(true)
                            }
                            is G1Event.HeadDown, is G1Event.CloseDashboard -> {
                                toggleListening(false)
                            }
                            else -> {}
                        }
                    }
                }
            }
        }
    }

    fun updateSourceLanguage(language: Language) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(sourceLanguage = language) }
        }
    }

    fun updateTargetLanguage(language: Language) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(targetLanguage = language) }
        }
    }

    fun updatePhoneMicGain(gain: Float) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(phoneMicGain = gain) }
        }
    }

    fun updateGlassesMicGain(gain: Float) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(glassesMicGain = gain) }
        }
    }

    fun updateSource(source: AudioSourceType) {
        viewModelScope.launch {
            repository.updateConfig { it.copy(audioSource = source) }
        }
    }

    private fun updateSourceInternal(source: AudioSourceType) {
        val targetCapture = if (source == AudioSourceType.G1_GLASSES_MIC) {
            glassesMicCapture
        } else {
            phoneMicCapture
        }
        sharedAudioCapture.setSource(targetCapture)

        if (source == AudioSourceType.G1_GLASSES_MIC && isCurrentlyListening) {
            g1Repository.setMicrophoneHeadLift(true)
        } else {
            g1Repository.setMicrophoneHeadLift(false)
        }
    }

    fun toggleListening(start: Boolean) {
        isCurrentlyListening = start
        if (start) {
            sharedAudioCapture.start()
            speechMonitor.startMonitoring()
            nativeSpeechTranscriber.startContinuousListening(config.value.transcribeSourceLanguageCode)
            if (config.value.audioSource == AudioSourceType.G1_GLASSES_MIC) {
                g1Repository.setMicrophoneHeadLift(true)
            }
        } else {
            sharedAudioCapture.stop()
            speechMonitor.stopMonitoring()
            nativeSpeechTranscriber.stopContinuousListening()
            g1Repository.setMicrophoneHeadLift(false)
        }
    }

    fun toggleG1Connect() {
        if (isConnected.value || isConnecting.value) {
            g1Repository.disconnect()
        } else {
            g1Repository.connectToGlasses()
        }
    }

    fun toggleAudioRecording() {
        if (isRecordingAudio.value) {
            audioRecorder.stopRecording()
        } else {
            audioRecorder.startRecording(config.value.sampleRate)
        }
    }

    fun clearSubtitles() {
        SubtitleBuffer.instance.clear()
    }

    override fun onCleared() {
        super.onCleared()
        sharedAudioCapture.stop()
        speechMonitor.stopMonitoring()
        nativeSpeechTranscriber.stopContinuousListening()
        g1Repository.setMicrophoneHeadLift(false)
        ttsManager.shutdown()
    }
}

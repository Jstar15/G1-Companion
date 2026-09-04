package com.g1.companion.v2.config

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.g1.companion.v2.BuildConfig
import com.g1.companion.v2.enums.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "g1_companion_v2_config")

class ConfigurationRepository(private val context: Context) {

    private val scope = CoroutineScope(Dispatchers.IO)

    private object Keys {
        val SAMPLE_RATE = intPreferencesKey("sample_rate")
        val AUDIO_SOURCE = stringPreferencesKey("audio_source")
        val PHONE_MIC_GAIN = floatPreferencesKey("phone_mic_gain")
        val GLASSES_MIC_GAIN = floatPreferencesKey("glasses_mic_gain")

        val MIN_PITCH_HZ = floatPreferencesKey("min_pitch_hz")
        val REQUIRED_SPEECH_DURATION_MS = longPreferencesKey("required_speech_duration_ms")
        val SILENCE_THRESHOLD_MS = longPreferencesKey("silence_threshold_ms")
        val MAX_RECORDING_DURATION_MS = longPreferencesKey("max_recording_duration_ms")
        val PRE_BUFFER_DELAY_MS = longPreferencesKey("pre_buffer_delay_ms")
        val POST_BUFFER_DELAY_MS = longPreferencesKey("post_buffer_delay_ms")

        val TRANSCRIPTION_SERVICE = stringPreferencesKey("transcription_service")
        val SOURCE_LANGUAGE = stringPreferencesKey("source_language")
        val OPENAI_API_KEY = stringPreferencesKey("openai_api_key")

        val TRANSLATION_ENABLED = booleanPreferencesKey("translation_enabled")
        val TRANSLATION_SERVICE = stringPreferencesKey("translation_service")
        val TARGET_LANGUAGE = stringPreferencesKey("target_language")
        val MERGE_GAP_MS = longPreferencesKey("merge_gap_ms")
        val CONTEXT_LIFETIME_MS = longPreferencesKey("context_lifetime_ms")

        val TTS_ENABLED = booleanPreferencesKey("tts_enabled")
        val TTS_SPEED = floatPreferencesKey("tts_speed")

        val GLASSES_ENABLED = booleanPreferencesKey("glasses_enabled")
        val DISPLAY_MODE = stringPreferencesKey("display_mode")
        val DISPLAY_DELAY_MS = intPreferencesKey("display_delay_ms")
        val MAX_LINES_PER_PAGE = intPreferencesKey("max_lines_per_page")
    }

    private val defaultApiKey: String = runCatching { BuildConfig.OPENAI_API_KEY }.getOrDefault("")

    private val _configFlow = MutableStateFlow(AppConfiguration(openAiApiKey = defaultApiKey))
    val configFlow: StateFlow<AppConfiguration> = _configFlow.asStateFlow()

    init {
        scope.launch {
            context.dataStore.data
                .catch { emit(emptyPreferences()) }
                .collect { prefs ->
                    val sampleRate = prefs[Keys.SAMPLE_RATE] ?: 48000
                    val audioSourceStr = prefs[Keys.AUDIO_SOURCE] ?: AudioSourceType.PHONE_MIC.name
                    val audioSource = runCatching { AudioSourceType.valueOf(audioSourceStr) }.getOrDefault(AudioSourceType.PHONE_MIC)
                    val phoneMicGain = prefs[Keys.PHONE_MIC_GAIN] ?: 1.0f
                    val glassesMicGain = prefs[Keys.GLASSES_MIC_GAIN] ?: 1.0f

                    val minPitchHz = prefs[Keys.MIN_PITCH_HZ] ?: 65f
                    val reqSpeechMs = prefs[Keys.REQUIRED_SPEECH_DURATION_MS] ?: 200L
                    val silenceMs = prefs[Keys.SILENCE_THRESHOLD_MS] ?: 300L
                    val maxRecMs = prefs[Keys.MAX_RECORDING_DURATION_MS] ?: 4000L
                    val preBufMs = prefs[Keys.PRE_BUFFER_DELAY_MS] ?: 250L
                    val postBufMs = prefs[Keys.POST_BUFFER_DELAY_MS] ?: 100L

                    val transcServiceStr = prefs[Keys.TRANSCRIPTION_SERVICE] ?: TranscriptionModel.CLOUD_WHISPER.name
                    val transcService = runCatching { TranscriptionModel.valueOf(transcServiceStr) }.getOrDefault(TranscriptionModel.CLOUD_WHISPER)
                    val sourceLangStr = prefs[Keys.SOURCE_LANGUAGE] ?: Language.ENGLISH.name
                    val sourceLang = runCatching { Language.valueOf(sourceLangStr) }.getOrDefault(Language.ENGLISH)
                    val apiKey = prefs[Keys.OPENAI_API_KEY] ?: defaultApiKey

                    val transEnabled = prefs[Keys.TRANSLATION_ENABLED] ?: true
                    val transServiceStr = prefs[Keys.TRANSLATION_SERVICE] ?: TranslationModel.GPT_4O_MINI.name
                    val transService = runCatching { TranslationModel.valueOf(transServiceStr) }.getOrDefault(TranslationModel.GPT_4O_MINI)
                    val targetLangStr = prefs[Keys.TARGET_LANGUAGE] ?: Language.THAI.name
                    val targetLang = runCatching { Language.valueOf(targetLangStr) }.getOrDefault(Language.THAI)
                    val mergeGapMs = prefs[Keys.MERGE_GAP_MS] ?: 500L
                    val contextLifeMs = prefs[Keys.CONTEXT_LIFETIME_MS] ?: 10000L

                    val ttsEnabled = prefs[Keys.TTS_ENABLED] ?: false
                    val ttsSpeed = prefs[Keys.TTS_SPEED] ?: 1.0f

                    val glassesEnabled = prefs[Keys.GLASSES_ENABLED] ?: true
                    val dispModeStr = prefs[Keys.DISPLAY_MODE] ?: GlassesDisplayMode.NATIVE_TEXT.name
                    val dispMode = runCatching { GlassesDisplayMode.valueOf(dispModeStr) }.getOrDefault(GlassesDisplayMode.NATIVE_TEXT)
                    val dispDelayMs = prefs[Keys.DISPLAY_DELAY_MS] ?: 200
                    val maxLines = prefs[Keys.MAX_LINES_PER_PAGE] ?: 3

                    _configFlow.value = AppConfiguration(
                        sampleRate = sampleRate,
                        audioSource = audioSource,
                        phoneMicGain = phoneMicGain,
                        glassesMicGain = glassesMicGain,
                        minPitchHz = minPitchHz,
                        requiredSpeechDurationMs = reqSpeechMs,
                        silenceThresholdMs = silenceMs,
                        maxRecordingDurationMs = maxRecMs,
                        preBufferDelayMs = preBufMs,
                        postBufferDelayMs = postBufMs,
                        transcriptionService = transcService,
                        sourceLanguage = sourceLang,
                        openAiApiKey = apiKey,
                        translationEnabled = transEnabled,
                        translationService = transService,
                        targetLanguage = targetLang,
                        mergeGapMs = mergeGapMs,
                        contextLifetimeMs = contextLifeMs,
                        ttsEnabled = ttsEnabled,
                        ttsSpeed = ttsSpeed,
                        glassesEnabled = glassesEnabled,
                        displayMode = dispMode,
                        displayDelayMs = dispDelayMs,
                        maxLinesPerPage = maxLines
                    )
                }
        }
    }

    suspend fun updateConfig(transform: (AppConfiguration) -> AppConfiguration) {
        val newConfig = transform(_configFlow.value)
        _configFlow.value = newConfig
        context.dataStore.edit { prefs ->
            prefs[Keys.SAMPLE_RATE] = newConfig.sampleRate
            prefs[Keys.AUDIO_SOURCE] = newConfig.audioSource.name
            prefs[Keys.PHONE_MIC_GAIN] = newConfig.phoneMicGain
            prefs[Keys.GLASSES_MIC_GAIN] = newConfig.glassesMicGain
            prefs[Keys.MIN_PITCH_HZ] = newConfig.minPitchHz
            prefs[Keys.REQUIRED_SPEECH_DURATION_MS] = newConfig.requiredSpeechDurationMs
            prefs[Keys.SILENCE_THRESHOLD_MS] = newConfig.silenceThresholdMs
            prefs[Keys.MAX_RECORDING_DURATION_MS] = newConfig.maxRecordingDurationMs
            prefs[Keys.PRE_BUFFER_DELAY_MS] = newConfig.preBufferDelayMs
            prefs[Keys.POST_BUFFER_DELAY_MS] = newConfig.postBufferDelayMs
            prefs[Keys.TRANSCRIPTION_SERVICE] = newConfig.transcriptionService.name
            prefs[Keys.SOURCE_LANGUAGE] = newConfig.sourceLanguage.name
            prefs[Keys.OPENAI_API_KEY] = newConfig.openAiApiKey
            prefs[Keys.TRANSLATION_ENABLED] = newConfig.translationEnabled
            prefs[Keys.TRANSLATION_SERVICE] = newConfig.translationService.name
            prefs[Keys.TARGET_LANGUAGE] = newConfig.targetLanguage.name
            prefs[Keys.MERGE_GAP_MS] = newConfig.mergeGapMs
            prefs[Keys.CONTEXT_LIFETIME_MS] = newConfig.contextLifetimeMs
            prefs[Keys.TTS_ENABLED] = newConfig.ttsEnabled
            prefs[Keys.TTS_SPEED] = newConfig.ttsSpeed
            prefs[Keys.GLASSES_ENABLED] = newConfig.glassesEnabled
            prefs[Keys.DISPLAY_MODE] = newConfig.displayMode.name
            prefs[Keys.DISPLAY_DELAY_MS] = newConfig.displayDelayMs
            prefs[Keys.MAX_LINES_PER_PAGE] = newConfig.maxLinesPerPage
        }
    }

    companion object {
        @Volatile
        private var instance: ConfigurationRepository? = null

        fun getInstance(context: Context): ConfigurationRepository {
            return instance ?: synchronized(this) {
                instance ?: ConfigurationRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}

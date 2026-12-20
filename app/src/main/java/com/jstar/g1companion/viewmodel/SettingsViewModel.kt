package com.jstar.g1companion.viewmodel

import android.app.Application
import android.content.Context
import android.util.Log
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jstar.g1companion.BuildConfig
import com.jstar.g1companion.service.MicLoopbackController
import com.jstar.g1companion.repository.G1Repository
import com.jstar.g1companion.translator.MlKitLanguageMapper
import com.jstar.g1companion.translator.MlKitTranslationManager
import com.jstar.g1companion.translator.TranslationEngine
import com.jstar.g1companion.utils.AudioCapturePipeline
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

data class BluetoothMicOption(val id: Int, val name: String)

class SettingsViewModel(
    application: Application,
    private val repository: G1Repository
) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("g1_settings", Context.MODE_PRIVATE)

    private val _sourceLanguage = MutableStateFlow(prefs.getString("source_lang", "th") ?: "th")
    val sourceLanguage = _sourceLanguage.asStateFlow()

    private val _themeMode = MutableStateFlow(prefs.getString("theme_mode", "system") ?: "system")
    val themeMode = _themeMode.asStateFlow()

    private val _targetLanguage = MutableStateFlow(prefs.getString("target_lang", "en") ?: "en")
    val targetLanguage = _targetLanguage.asStateFlow()

    private val _streamToGlasses = MutableStateFlow(prefs.getBoolean("stream_to_glasses", true))
    val streamToGlasses = _streamToGlasses.asStateFlow()

    private val _forceBitmapHud = MutableStateFlow(prefs.getBoolean("force_bitmap_hud", false))
    val forceBitmapHud = _forceBitmapHud.asStateFlow()

    private val _developerMode = MutableStateFlow(prefs.getBoolean("developer_mode", false))
    val developerMode = _developerMode.asStateFlow()

    private val _isHighPassEnabled = MutableStateFlow(prefs.getBoolean("high_pass_filter", true))
    val isHighPassEnabled = _isHighPassEnabled.asStateFlow()

    private val _isRNNoiseEnabled = MutableStateFlow(prefs.getBoolean("rn_noise", true))
    val isRNNoiseEnabled = _isRNNoiseEnabled.asStateFlow()

    private val _isDeepFilterEnabled = MutableStateFlow(prefs.getBoolean("deep_filter", true))
    val isDeepFilterEnabled = _isDeepFilterEnabled.asStateFlow()

    private val _deepFilterStrength = MutableStateFlow(prefs.getFloat("deep_filter_strength", 0.72f))
    val deepFilterStrength = _deepFilterStrength.asStateFlow()

    private val _isHardwareNSEnabled = MutableStateFlow(prefs.getBoolean("hw_ns", true))
    val isHardwareNSEnabled = _isHardwareNSEnabled.asStateFlow()

    private val _isHardwareAGCEnabled = MutableStateFlow(prefs.getBoolean("hw_agc", true))
    val isHardwareAGCEnabled = _isHardwareAGCEnabled.asStateFlow()

    private val _yamnetThreshold = MutableStateFlow(prefs.getFloat("yamnet_threshold", 0.1f))
    val yamnetThreshold = _yamnetThreshold.asStateFlow()

    private val _vadSensitivity = MutableStateFlow(prefs.getString("vad_sensitivity", "NORMAL") ?: "NORMAL")
    val vadSensitivity = _vadSensitivity.asStateFlow()

    private val _isCloudVadEnabled = MutableStateFlow(prefs.getBoolean("cloud_vad_enabled", true))
    val isCloudVadEnabled = _isCloudVadEnabled.asStateFlow()

    private val _debounceDelayMs = MutableStateFlow(prefs.getLong("debounce_delay_ms", 900L))
    val debounceDelayMs = _debounceDelayMs.asStateFlow()

    private val _whisperModel = MutableStateFlow(
        com.jstar.g1companion.download.ZipformerModelSpec.migrateLegacyModelName(
            prefs.getString("whisper_model", "Native (Android)") ?: "Native (Android)"
        ) ?: "Native (Android)"
    )
    val whisperModel = _whisperModel.asStateFlow()

    private val _translateModel = MutableStateFlow(prefs.getString("translate_model", "Local ONNX") ?: "Local ONNX")
    val translateModel = _translateModel.asStateFlow()

    private val _audioSource = MutableStateFlow(loadDefaultMicSource())
    val audioSource = _audioSource.asStateFlow()

    private val _liveTranslationSource = MutableStateFlow(MicLoopbackController.AudioSource.PHONE)
    val liveTranslationSource = _liveTranslationSource.asStateFlow()

    private val audioManager = application.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val audioPipeline = AudioCapturePipeline(application)

    private val _availableBluetoothMics = MutableStateFlow<List<BluetoothMicOption>>(emptyList())
    val availableBluetoothMics = _availableBluetoothMics.asStateFlow()

    private val _selectedBluetoothMicId = MutableStateFlow<Int?>(
        prefs.getInt("selected_bt_mic_id", -1).takeIf { it != -1 }
    )
    val selectedBluetoothMicId = _selectedBluetoothMicId.asStateFlow()

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshBluetoothMics()
        }
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshBluetoothMics()
        }
    }

    private val _audioGain = MutableStateFlow(prefs.getFloat("audio_gain", 100.0f))
    val audioGain = _audioGain.asStateFlow()

    private val _hudShowOriginal = MutableStateFlow(prefs.getBoolean("hud_show_original", false))
    val hudShowOriginal = _hudShowOriginal.asStateFlow()

    private val _hudReadPace = MutableStateFlow(prefs.getFloat("hud_read_pace", 1.0f))
    val hudReadPace = _hudReadPace.asStateFlow()

    private val _aiTeleprompterSpeed = MutableStateFlow(
        prefs.getFloat("ai_teleprompter_speed", 1.0f).coerceIn(
            com.jstar.g1companion.core.G1DisplayManager.MIN_AI_TELEPROMPTER_SPEED,
            com.jstar.g1companion.core.G1DisplayManager.MAX_AI_TELEPROMPTER_SPEED
        )
    )
    val aiTeleprompterSpeed = _aiTeleprompterSpeed.asStateFlow()

    private val _hudTextWidth = MutableStateFlow(
        prefs.getInt("hud_text_width", com.jstar.g1companion.core.G1DisplayManager.DEFAULT_CHARS_PER_LINE)
            .coerceIn(
                com.jstar.g1companion.core.G1DisplayManager.MIN_CHARS_PER_LINE,
                com.jstar.g1companion.core.G1DisplayManager.MAX_CHARS_PER_LINE_LIMIT
            )
    )
    val hudTextWidth = _hudTextWidth.asStateFlow()

    private val _isAdaptiveMicGainEnabled = MutableStateFlow(prefs.getBoolean("adaptive_mic_gain", false))
    val isAdaptiveMicGainEnabled = _isAdaptiveMicGainEnabled.asStateFlow()

    private val _isAutoAdaptiveAudioEnabled = MutableStateFlow(prefs.getBoolean("auto_adaptive_audio", true))
    val isAutoAdaptiveAudioEnabled = _isAutoAdaptiveAudioEnabled.asStateFlow()

    private val _isNeuralAdaptiveAudioEnabled = MutableStateFlow(prefs.getBoolean("neural_adaptive_audio", true))
    val isNeuralAdaptiveAudioEnabled = _isNeuralAdaptiveAudioEnabled.asStateFlow()

    /** Companion AI is close-talk by default; far-field adaptive DSP stays off unless opted in. */
    private val _isAssistantDspEnabled = MutableStateFlow(prefs.getBoolean("assistant_dsp_enabled", false))
    val isAssistantDspEnabled = _isAssistantDspEnabled.asStateFlow()

    private val _isSpeakerChangeDetectionEnabled = MutableStateFlow(prefs.getBoolean("speaker_change_detection", true))
    val isSpeakerChangeDetectionEnabled = _isSpeakerChangeDetectionEnabled.asStateFlow()

    // Encrypted at rest (Keystore AES-GCM). The first read migrates a plaintext `api_key` out of
    // g1_settings and deletes it there; see SecureSecrets.
    private val _apiKey = MutableStateFlow(
        com.jstar.g1companion.utils.SecureSecrets.migrateLegacyApiKey(
            context = application,
            legacyPrefsName = "g1_settings",
            fallback = BuildConfig.OPENAI_API_KEY
        )
    )
    val apiKey = _apiKey.asStateFlow()

    // DeepSeek key, stored exactly like the OpenAI one. Read lazily: most users never set it.
    private val _deepSeekApiKey = MutableStateFlow(
        com.jstar.g1companion.utils.SecureSecrets.getDeepSeekKey(application).orEmpty()
    )
    val deepSeekApiKey = _deepSeekApiKey.asStateFlow()

    /**
     * Language the assistant's recogniser listens for. Deliberately separate from the translate
     * source language: talking to the assistant and translating a conversation are different tasks,
     * and English is the sane default for the assistant.
     */
    private val _assistantLanguage = MutableStateFlow(
        com.jstar.g1companion.transcribe.AssistantLanguage.normalize(
            prefs.getString("assistant_language", null)
        )
    )
    val assistantLanguage = _assistantLanguage.asStateFlow()

    /** Code -> display name, derived from the same catalogue the rest of settings uses. */
    private fun assistantLanguageNames(): Map<String, String> = supportedLanguages.entries
        .associate { (name, code) -> code.lowercase() to name }

    fun assistantLanguageLabel(code: String? = _assistantLanguage.value): String =
        com.jstar.g1companion.transcribe.AssistantLanguage.label(code, assistantLanguageNames())

    /** Names offered by the picker, alphabetically. */
    fun assistantLanguageNamesInOrder(): List<String> = supportedLanguages.keys.sorted()

    fun assistantLanguageCodeFor(name: String): String? = supportedLanguages[name]

    fun setAssistantLanguage(code: String) {
        val normalized = com.jstar.g1companion.transcribe.AssistantLanguage.normalize(code)
        _assistantLanguage.value = normalized
        prefs.edit().putString("assistant_language", normalized).apply()
    }

    private val _shortcutActions = MutableStateFlow(loadShortcutActions())
    val shortcutActions = _shortcutActions.asStateFlow()

    private val _defaultMicSource = MutableStateFlow(loadDefaultMicSource())
    val defaultMicSource = _defaultMicSource.asStateFlow()
    val isConnected = repository.isConnected

    private fun loadDefaultMicSource(): MicLoopbackController.AudioSource {
        val raw = prefs.getString("default_mic_source", null)
        return MicLoopbackController.AudioSource.entries.firstOrNull { it.name == raw }
            ?: MicLoopbackController.AudioSource.GLASSES
    }

    private fun loadShortcutActions(): Map<com.jstar.g1companion.core.G1ShortcutTrigger, com.jstar.g1companion.core.G1ShortcutAction> {
        return com.jstar.g1companion.core.G1ShortcutTrigger.entries.associateWith { trigger ->
            val resolved = com.jstar.g1companion.core.G1ShortcutAction.fromStored(
                prefs.getString(trigger.prefKey, null),
                trigger.defaultAction
            )
            if (resolved in trigger.allowedActions) resolved else trigger.defaultAction
        }
    }

    companion object {
        val MODEL_OFFLINE_THAI_ZIPFORMER = com.jstar.g1companion.download.ZipformerModelSpec.THAI.modelName
        val MODEL_OFFLINE_ENGLISH = com.jstar.g1companion.download.ZipformerModelSpec.ENGLISH.modelName
        val MODEL_OFFLINE_SPANISH = com.jstar.g1companion.download.ZipformerModelSpec.SPANISH.modelName

        /** One picker row for every on-device ONNX engine; language picks the 1:1 bundle. */
        const val MODEL_LOCAL_OFFLINE = "Local Offline (ONNX)"

        /** Kept so pre-upgrade call sites/tests that still use the old name keep compiling. */
        @Deprecated("Use MODEL_OFFLINE_ENGLISH", ReplaceWith("MODEL_OFFLINE_ENGLISH"))
        val MODEL_OFFLINE_ENGLISH_ZIPFORMER = MODEL_OFFLINE_ENGLISH

        /** The language a given ONNX bundle decodes (null for Native / cloud models). */
        fun lockedSourceLanguageForModel(model: String): String? =
            com.jstar.g1companion.download.ZipformerModelSpec.findByModelName(model)?.languageCode

        /** True when the model runs entirely on-device (one ONNX bundle per language). */
        fun isOfflineModel(model: String): Boolean =
            com.jstar.g1companion.download.ZipformerModelSpec.findByModelName(model) != null

        /**
         * Every language we ship an offline ONNX bundle for. In Local Offline mode the picker
         * offers all of them; choosing a language selects its 1:1 model.
         */
        fun supportedOfflineLanguages(all: Map<String, String>): Map<String, String> {
            val codes = com.jstar.g1companion.download.ZipformerModelSpec.ALL
                .map { it.languageCode }
                .toSet()
            return all.filterValues { it in codes }
        }

        /**
         * The source languages a transcription model can decode. Local Offline exposes every
         * language that has an ONNX bundle (currently Thai + English); Native/cloud expose all.
         */
        fun filterSourceLanguagesForModel(
            model: String,
            all: Map<String, String>
        ): Map<String, String> =
            if (isOfflineModel(model)) supportedOfflineLanguages(all) else all

        /**
         * Resolve the single "Local Offline (ONNX)" row to the 1:1 bundle for [languageCode].
         * Falls back to the Thai bundle when that language has no local model.
         */
        fun resolveLocalOfflineModel(languageCode: String): String =
            (com.jstar.g1companion.download.ZipformerModelSpec.ALL
                .firstOrNull { it.languageCode == languageCode }
                ?: com.jstar.g1companion.download.ZipformerModelSpec.THAI).modelName
    }

    /**
     * Source languages offered for the currently selected transcription model. Language pickers use
     * this instead of [supportedLanguages].
     */
    fun sourceLanguagesForModel(model: String = _whisperModel.value): Map<String, String> =
        filterSourceLanguagesForModel(model, supportedLanguages)

    /** The ONNX bundle that decodes [code], or null when the language has no local model. */
    fun offlineModelForLanguage(code: String): com.jstar.g1companion.download.ZipformerModelSpec? =
        com.jstar.g1companion.download.ZipformerModelSpec.ALL
            .firstOrNull { it.languageCode == code }

    /** How the model selection row is labelled: all ONNX bundles collapse to one option. */
    fun whisperModelLabel(model: String = _whisperModel.value): String =
        if (isOfflineModel(model)) MODEL_LOCAL_OFFLINE else model

    /** Whether [code] can be the source language for the current model. */
    fun canSelectSourceLanguage(
        code: String,
        model: String = _whisperModel.value
    ): Boolean = sourceLanguagesForModel(model).values.any { it == code }

    val whisperModelOptions = listOf(
        "Native (Android)",
        MODEL_LOCAL_OFFLINE,
        "gpt-realtime-2.1-mini"
    )
    val translateModelOptions = listOf(
        "Local ONNX",
        TranslationEngine.MODEL_GOOGLE_OFFLINE,
        // DeepSeek speaks the same chat-completions protocol as OpenAI, and is much cheaper/faster
        // for the short ASR fragments a live interpreter sends. deepseek-chat is the low-latency
        // one; deepseek-reasoner trades latency for reasoning on hard sentences.
        TranslationEngine.MODEL_DEEPSEEK_CHAT,
        TranslationEngine.MODEL_DEEPSEEK_REASONER,
        "gpt-4.1-mini",
        "gpt-5-mini",
        "gpt-4o-mini",
        "gpt-4o"
    )

    val mlKitTranslationManager = MlKitTranslationManager()
    val downloadedMlKitLanguages = mlKitTranslationManager.downloadedLanguages
    val downloadingMlKitLanguages = mlKitTranslationManager.downloadingLanguages
    val mlKitPackError = mlKitTranslationManager.packError

    val supportedLanguages = mapOf(
        "Arabic" to "ar",
        "Bengali" to "bn",
        "Burmese" to "my",
        "Chinese" to "zh",
        "Czech" to "cs",
        "Danish" to "da",
        "Dutch" to "nl",
        "English" to "en",
        "Finnish" to "fi",
        "French" to "fr",
        "German" to "de",
        "Greek" to "el",
        "Gujarati" to "gu",
        "Hebrew" to "he",
        "Hindi" to "hi",
        "Hungarian" to "hu",
        "Indonesian" to "id",
        "Italian" to "it",
        "Japanese" to "ja",
        "Kannada" to "kn",
        "Khmer" to "km",
        "Korean" to "ko",
        "Lao" to "lo",
        "Malay" to "ms",
        "Malayalam" to "ml",
        "Marathi" to "mr",
        "Nepali" to "ne",
        "Norwegian" to "no",
        "Polish" to "pl",
        "Portuguese" to "pt",
        "Punjabi" to "pa",
        "Romanian" to "ro",
        "Russian" to "ru",
        "Spanish" to "es",
        "Swedish" to "sv",
        "Tagalog" to "tl",
        "Tamil" to "ta",
        "Telugu" to "te",
        "Thai" to "th",
        "Turkish" to "tr",
        "Ukrainian" to "uk",
        "Urdu" to "ur",
        "Vietnamese" to "vi"
    )

    val mlKitSupportedLanguages: Map<String, String> = supportedLanguages.filterValues {
        MlKitLanguageMapper.isSupported(it)
    }

    init {
        lockedSourceLanguageForModel(_whisperModel.value)?.let { locked ->
            if (_sourceLanguage.value != locked) {
                _sourceLanguage.value = locked
                prefs.edit().putString("source_lang", locked).apply()
            }
        }
        refreshMlKitLanguagePacks()
        repository.displayManager.forceBitmapMode = _forceBitmapHud.value
        repository.displayManager.readPaceMultiplier = _hudReadPace.value
        repository.displayManager.aiTeleprompterSpeed = _aiTeleprompterSpeed.value
        repository.displayManager.showOriginalText = _hudShowOriginal.value
        repository.displayManager.maxCharsPerLine = _hudTextWidth.value
        refreshBluetoothMics()
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, Handler(Looper.getMainLooper()))

        // Auto-apply saved default mic (e.g. G1 Glasses) on connect, and fall back safely on disconnect
        repository.isConnected.onEach { connected ->
            if (connected) {
                val pref = _defaultMicSource.value
                if (pref == MicLoopbackController.AudioSource.GLASSES) {
                    _liveTranslationSource.value = MicLoopbackController.AudioSource.GLASSES
                } else if (pref == MicLoopbackController.AudioSource.MIXED) {
                    _liveTranslationSource.value = MicLoopbackController.AudioSource.MIXED
                } else if (pref == MicLoopbackController.AudioSource.BLUETOOTH && _availableBluetoothMics.value.isNotEmpty()) {
                    _liveTranslationSource.value = MicLoopbackController.AudioSource.BLUETOOTH
                } else {
                    _liveTranslationSource.value = MicLoopbackController.AudioSource.PHONE
                }
            } else {
                if (_audioSource.value == MicLoopbackController.AudioSource.GLASSES) {
                    _audioSource.value = MicLoopbackController.AudioSource.PHONE
                }
                if (_liveTranslationSource.value == MicLoopbackController.AudioSource.GLASSES) {
                    _liveTranslationSource.value = MicLoopbackController.AudioSource.PHONE
                } else if (_defaultMicSource.value == MicLoopbackController.AudioSource.MIXED) {
                    // Mixed stays selected while the glasses are away; the capture layer degrades to
                    // the available primary mic instead of silently reverting the preference.
                    _liveTranslationSource.value = MicLoopbackController.AudioSource.MIXED
                }
            }
        }.launchIn(viewModelScope)
    }

    fun setSourceLanguage(code: String) {
        val offline = com.jstar.g1companion.download.ZipformerModelSpec
            .findByModelName(_whisperModel.value)
        if (offline != null) {
            // 1:1 language -> ONNX bundle: picking a language picks its model.
            val target = offlineModelForLanguage(code) ?: return
            _whisperModel.value = target.modelName
            _sourceLanguage.value = code
            prefs.edit()
                .putString("whisper_model", target.modelName)
                .putString("source_lang", code)
                .apply()
            return
        }
        // Guard: never accept a language the selected cloud/Native model cannot decode.
        if (supportedLanguages.values.none { it == code }) return
        _sourceLanguage.value = code 
        prefs.edit().putString("source_lang", code).apply()
    }
    fun setThemeMode(mode: String) {
        _themeMode.value = mode
        prefs.edit().putString("theme_mode", mode).apply()
    }
    fun setTargetLanguage(code: String) { 
        _targetLanguage.value = code 
        prefs.edit().putString("target_lang", code).apply()
    }
    fun swapLanguages() {
        val currentSource = _sourceLanguage.value
        val currentTarget = _targetLanguage.value
        // Swapping is only possible when the target can also be a source for this model.
        if (!canSelectSourceLanguage(currentTarget)) return
        setSourceLanguage(currentTarget)
        _targetLanguage.value = currentSource
        prefs.edit().putString("target_lang", currentSource).apply()
    }
    fun setStreamToGlasses(enabled: Boolean) { 
        _streamToGlasses.value = enabled 
        prefs.edit().putBoolean("stream_to_glasses", enabled).apply()
    }
    fun setForceBitmapHud(enabled: Boolean) {
        _forceBitmapHud.value = enabled
        prefs.edit().putBoolean("force_bitmap_hud", enabled).apply()
        repository.displayManager.forceBitmapMode = enabled
    }
    fun setHighPassEnabled(enabled: Boolean) {
        _isHighPassEnabled.value = enabled
        prefs.edit().putBoolean("high_pass_filter", enabled).apply()
    }
    fun setRNNoiseEnabled(enabled: Boolean) { 
        _isRNNoiseEnabled.value = enabled 
        prefs.edit().putBoolean("rn_noise", enabled).apply()
    }
    fun setDeepFilterEnabled(enabled: Boolean) { 
        _isDeepFilterEnabled.value = enabled 
        prefs.edit().putBoolean("deep_filter", enabled).apply()
    }
    fun setDeepFilterStrength(strength: Float) {
        _deepFilterStrength.value = strength
        prefs.edit().putFloat("deep_filter_strength", strength).apply()
    }
    fun setHardwareNSEnabled(enabled: Boolean) {
        _isHardwareNSEnabled.value = enabled
        prefs.edit().putBoolean("hw_ns", enabled).apply()
    }
    fun setHardwareAGCEnabled(enabled: Boolean) {
        _isHardwareAGCEnabled.value = enabled
        prefs.edit().putBoolean("hw_agc", enabled).apply()
    }
    fun setYamnetThreshold(threshold: Float) {
        _yamnetThreshold.value = threshold
        prefs.edit().putFloat("yamnet_threshold", threshold).apply()
    }
    fun setVadSensitivity(mode: String) {
        _vadSensitivity.value = mode
        prefs.edit().putString("vad_sensitivity", mode).apply()
    }
    fun setCloudVadEnabled(enabled: Boolean) {
        _isCloudVadEnabled.value = enabled
        prefs.edit().putBoolean("cloud_vad_enabled", enabled).apply()
    }
    fun setDebounceDelayMs(delayMs: Long) {
        _debounceDelayMs.value = delayMs
        prefs.edit().putLong("debounce_delay_ms", delayMs).apply()
    }
    fun setWhisperModel(option: String) {
        // One Local Offline row: resolve it to the 1:1 bundle for the current language (Thai if the
        // current language has no local model) so the stored value is always a real spec name.
        val model = if (option == MODEL_LOCAL_OFFLINE) {
            resolveLocalOfflineModel(_sourceLanguage.value)
        } else {
            option
        }
        _whisperModel.value = model
        val editor = prefs.edit().putString("whisper_model", model)
        lockedSourceLanguageForModel(model)?.let { locked ->
            _sourceLanguage.value = locked
            editor.putString("source_lang", locked)
        }
        editor.apply()
    }
    fun setTranslateModel(model: String) { 
        _translateModel.value = model 
        prefs.edit().putString("translate_model", model).apply()
    }
    fun setAudioSource(source: MicLoopbackController.AudioSource) {
        _audioSource.value = source
        _defaultMicSource.value = source
        prefs.edit().putString("default_mic_source", source.name).apply()
    }
    fun setLiveTranslationSource(source: MicLoopbackController.AudioSource) {
        _liveTranslationSource.value = source
        _defaultMicSource.value = source
        prefs.edit().putString("default_mic_source", source.name).apply()
    }

    fun setDefaultMicSource(source: MicLoopbackController.AudioSource) {
        _defaultMicSource.value = source
        prefs.edit().putString("default_mic_source", source.name).apply()
        if (source != MicLoopbackController.AudioSource.GLASSES || isConnected.value) {
            _liveTranslationSource.value = source
        }
    }
    fun setAudioGain(gain: Float) { 
        _audioGain.value = gain 
        prefs.edit().putFloat("audio_gain", gain).apply()
    }
    /** Shows the recognised source text above the translation on the lens. */
    fun setHudShowOriginal(enabled: Boolean) {
        _hudShowOriginal.value = enabled
        prefs.edit().putBoolean("hud_show_original", enabled).apply()
        repository.displayManager.showOriginalText = enabled
    }

    fun setHudReadPace(multiplier: Float) {
        val clamped = multiplier.coerceIn(0.5f, 2.0f)
        _hudReadPace.value = clamped
        repository.displayManager.readPaceMultiplier = clamped
        prefs.edit().putFloat("hud_read_pace", clamped).apply()
    }

    val aiTeleprompterSpeedSteps: List<Float> = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    fun setAiTeleprompterSpeed(speed: Float) {
        val clamped = speed.coerceIn(
            com.jstar.g1companion.core.G1DisplayManager.MIN_AI_TELEPROMPTER_SPEED,
            com.jstar.g1companion.core.G1DisplayManager.MAX_AI_TELEPROMPTER_SPEED
        )
        _aiTeleprompterSpeed.value = clamped
        repository.displayManager.aiTeleprompterSpeed = clamped
        prefs.edit().putFloat("ai_teleprompter_speed", clamped).apply()
    }

    fun stepAiTeleprompterSpeed(delta: Int) {
        val current = _aiTeleprompterSpeed.value
        val closestIndex = aiTeleprompterSpeedSteps.indices.minByOrNull {
            kotlin.math.abs(aiTeleprompterSpeedSteps[it] - current)
        } ?: 2
        val targetIndex = (closestIndex + delta).coerceIn(0, aiTeleprompterSpeedSteps.lastIndex)
        setAiTeleprompterSpeed(aiTeleprompterSpeedSteps[targetIndex])
    }

    fun aiTeleprompterSpeedLabel(speed: Float = _aiTeleprompterSpeed.value): String = when {
        speed <= 0.6f -> "0.5× (Very slow)"
        speed <= 0.85f -> "0.75× (Slow)"
        speed <= 1.12f -> "1.0× (Normal)"
        speed <= 1.37f -> "1.25× (Fast)"
        speed <= 1.75f -> "1.5× (Faster)"
        else -> "2.0× (Very fast)"
    }

    fun aiTeleprompterSpeedShortLabel(speed: Float = _aiTeleprompterSpeed.value): String = when {
        speed <= 0.6f -> "0.5×"
        speed <= 0.85f -> "0.75×"
        speed <= 1.12f -> "1.0×"
        speed <= 1.37f -> "1.25×"
        speed <= 1.75f -> "1.5×"
        else -> "2.0×"
    }

    fun aiTeleprompterSpeedOptions(): List<String> =
        aiTeleprompterSpeedSteps.map { aiTeleprompterSpeedLabel(it) }

    fun aiTeleprompterSpeedForLabel(label: String): Float? =
        aiTeleprompterSpeedSteps.firstOrNull { aiTeleprompterSpeedLabel(it) == label }
    fun setHudTextWidth(charsPerLine: Int) {
        val clamped = charsPerLine.coerceIn(
            com.jstar.g1companion.core.G1DisplayManager.MIN_CHARS_PER_LINE,
            com.jstar.g1companion.core.G1DisplayManager.MAX_CHARS_PER_LINE_LIMIT
        )
        _hudTextWidth.value = clamped
        repository.displayManager.maxCharsPerLine = clamped
        prefs.edit().putInt("hud_text_width", clamped).apply()
    }
    fun setAdaptiveMicGainEnabled(enabled: Boolean) {
        _isAdaptiveMicGainEnabled.value = enabled
        prefs.edit().putBoolean("adaptive_mic_gain", enabled).apply()
    }
    fun setAutoAdaptiveAudioEnabled(enabled: Boolean) {
        _isAutoAdaptiveAudioEnabled.value = enabled
        prefs.edit().putBoolean("auto_adaptive_audio", enabled).apply()
    }
    fun setNeuralAdaptiveAudioEnabled(enabled: Boolean) {
        _isNeuralAdaptiveAudioEnabled.value = enabled
        prefs.edit().putBoolean("neural_adaptive_audio", enabled).apply()
    }
    fun setAssistantDspEnabled(enabled: Boolean) {
        _isAssistantDspEnabled.value = enabled
        prefs.edit().putBoolean("assistant_dsp_enabled", enabled).apply()
    }
    fun setSpeakerChangeDetectionEnabled(enabled: Boolean) {
        _isSpeakerChangeDetectionEnabled.value = enabled
        prefs.edit().putBoolean("speaker_change_detection", enabled).apply()
    }
    /**
     * Stores the API key in the encrypted store only; the plaintext field in `g1_settings` is no
     * longer written.
     *
     * The in-memory value follows only a durable write, so a failed Keystore operation cannot make
     * the UI claim a key is saved while the store is empty.
     */
    fun setApiKey(key: String) {
        val stored = if (key.trim().isEmpty()) {
            com.jstar.g1companion.utils.SecureSecrets.clearApiKey(getApplication())
        } else {
            com.jstar.g1companion.utils.SecureSecrets.setApiKey(getApplication(), key)
        }
        if (stored) {
            _apiKey.value = key.trim()
        } else {
            Log.e("SettingsViewModel", "Could not persist the API key; keeping the previous value")
        }
    }
    fun setDeepSeekApiKey(key: String) {
        val stored = if (key.trim().isEmpty()) {
            com.jstar.g1companion.utils.SecureSecrets.clearDeepSeekKey(getApplication())
        } else {
            com.jstar.g1companion.utils.SecureSecrets.setDeepSeekKey(getApplication(), key)
        }
        if (stored) {
            _deepSeekApiKey.value = key.trim()
        } else {
            Log.e("SettingsViewModel", "Could not persist the DeepSeek key; keeping the previous value")
        }
    }

    fun setDeveloperMode(enabled: Boolean) {
        _developerMode.value = enabled
        prefs.edit().putBoolean("developer_mode", enabled).apply()
    }

    fun actionFor(trigger: com.jstar.g1companion.core.G1ShortcutTrigger): com.jstar.g1companion.core.G1ShortcutAction {
        return _shortcutActions.value[trigger] ?: trigger.defaultAction
    }

    fun setShortcutAction(
        trigger: com.jstar.g1companion.core.G1ShortcutTrigger,
        action: com.jstar.g1companion.core.G1ShortcutAction
    ) {
        val safeAction = if (action in trigger.allowedActions) action else trigger.defaultAction
        val updated = _shortcutActions.value.toMutableMap()
        updated[trigger] = safeAction
        _shortcutActions.value = updated
        prefs.edit().putString(trigger.prefKey, safeAction.name).apply()
    }

    fun resetShortcutsToDefaults() {
        val editor = prefs.edit()
        val defaults = com.jstar.g1companion.core.G1ShortcutTrigger.entries.associateWith { trigger ->
            editor.putString(trigger.prefKey, trigger.defaultAction.name)
            trigger.defaultAction
        }
        editor.apply()
        _shortcutActions.value = defaults
    }

    fun refreshBluetoothMics() {
        val options = audioPipeline.getAvailableBluetoothInputDevices()
            .distinctBy { it.id }
            .map { dev ->
                BluetoothMicOption(
                    id = dev.id,
                    name = dev.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Bluetooth Headset"
                )
            }
        _availableBluetoothMics.value = options

        val currentId = _selectedBluetoothMicId.value
        if (options.isEmpty()) {
            if (_liveTranslationSource.value == MicLoopbackController.AudioSource.BLUETOOTH) {
                _liveTranslationSource.value = MicLoopbackController.AudioSource.PHONE
            }
            if (_audioSource.value == MicLoopbackController.AudioSource.BLUETOOTH) {
                _audioSource.value = MicLoopbackController.AudioSource.PHONE
            }
        } else if (currentId == null || options.none { it.id == currentId }) {
            setSelectedBluetoothMicId(options.first().id)
        }
    }

    fun setSelectedBluetoothMicId(id: Int?) {
        _selectedBluetoothMicId.value = id
        prefs.edit().putInt("selected_bt_mic_id", id ?: -1).apply()
    }

    fun refreshMlKitLanguagePacks() {
        viewModelScope.launch {
            mlKitTranslationManager.refreshDownloadedModels()
        }
    }

    fun downloadMlKitLanguagePack(appLangCode: String) {
        viewModelScope.launch {
            mlKitTranslationManager.downloadLanguagePack(appLangCode)
        }
    }

    fun deleteMlKitLanguagePack(appLangCode: String) {
        viewModelScope.launch {
            mlKitTranslationManager.deleteLanguagePack(appLangCode)
        }
    }

    fun clearMlKitPackError() {
        mlKitTranslationManager.clearPackError()
    }

    override fun onCleared() {
        mlKitTranslationManager.close()
        try {
            audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        } catch (_: Exception) {}
        super.onCleared()
    }
}

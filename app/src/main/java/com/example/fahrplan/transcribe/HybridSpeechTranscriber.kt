package com.example.fahrplan.transcribe

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

enum class HybridBackend { NATIVE, CLOUD }

/**
 * Pure-Kotlin hysteresis state machine deciding when to escalate from free Native Android SODA
 * to Paid Cloud (`gpt-realtime-2.1-mini`) and when to de-escalate back to Native to save credits.
 */
class HybridEscalationController(
    private val escalateTicksRequired: Int = 30,   // ~3.0s sustained heavy noise/music
    private val deescalateTicksRequired: Int = 60  // ~6.0s sustained quiet room
) {
    var activeBackend: HybridBackend = HybridBackend.NATIVE
        private set

    private var noisyStreak = 0
    private var quietStreak = 0

    fun reset() {
        activeBackend = HybridBackend.NATIVE
        noisyStreak = 0
        quietStreak = 0
    }

    /** Returns the new [HybridBackend] if a transition occurred, or null if unchanged. */
    fun update(isHeavyNoiseOrMusic: Boolean, hasCloudKey: Boolean): HybridBackend? {
        if (!hasCloudKey) {
            if (activeBackend == HybridBackend.CLOUD) {
                reset()
                return HybridBackend.NATIVE
            }
            return null
        }

        if (isHeavyNoiseOrMusic) {
            noisyStreak++
            quietStreak = 0
            if (activeBackend == HybridBackend.NATIVE && noisyStreak >= escalateTicksRequired) {
                activeBackend = HybridBackend.CLOUD
                noisyStreak = 0
                return HybridBackend.CLOUD
            }
        } else {
            quietStreak++
            noisyStreak = 0
            if (activeBackend == HybridBackend.CLOUD && quietStreak >= deescalateTicksRequired) {
                activeBackend = HybridBackend.NATIVE
                quietStreak = 0
                return HybridBackend.NATIVE
            }
        }
        return null
    }
}

/**
 * Selectable `"Hybrid (Native + Cloud)"` TranscriberEngine.
 * Runs free Native Android SODA in quiet rooms and automatically escalates to Cloud
 * (`gpt-realtime-2.1-mini`) only during sustained street/cafe/music noise, closing the
 * Cloud WebSocket as soon as the environment quiets down.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HybridSpeechTranscriber(
    private val scope: CoroutineScope,
    private val nativeEngine: NativeSpeechTranscriber,
    private val cloudEngine: CloudWhisperTranscriber
) : TranscriberEngine {

    companion object {
        private const val TAG = "HybridTranscriber"
        const val MODEL_NAME = "Hybrid (Native + Cloud)"
    }

    private val controller = HybridEscalationController()
    private val _activeBackend = MutableStateFlow(HybridBackend.NATIVE)
    val activeBackend: StateFlow<HybridBackend> = _activeBackend.asStateFlow()

    @Volatile private var isRunning = false
    private val switchLock = Any()

    private fun activeEngine(): TranscriberEngine =
        if (_activeBackend.value == HybridBackend.CLOUD) cloudEngine else nativeEngine

    override var apiKey: String
        get() = cloudEngine.apiKey
        set(value) { cloudEngine.apiKey = value }

    override var sourceLanguage: String
        get() = nativeEngine.sourceLanguage
        set(value) {
            nativeEngine.sourceLanguage = value
            cloudEngine.sourceLanguage = value
        }

    override var vadSensitivity: String
        get() = cloudEngine.vadSensitivity
        set(value) {
            nativeEngine.vadSensitivity = value
            cloudEngine.vadSensitivity = value
        }

    override var isCloudVadEnabled: Boolean
        get() = cloudEngine.isCloudVadEnabled
        set(value) {
            nativeEngine.isCloudVadEnabled = value
            cloudEngine.isCloudVadEnabled = value
        }

    override var model: String = MODEL_NAME

    override var vadSilenceFrames: Int
        get() = cloudEngine.vadSilenceFrames
        set(value) {
            nativeEngine.vadSilenceFrames = value
            cloudEngine.vadSilenceFrames = value
        }

    override var onFinalPhrase: ((String) -> Unit)? = null
        set(value) {
            field = value
            nativeEngine.onFinalPhrase = value
            cloudEngine.onFinalPhrase = value
        }

    override val shouldBypassNoiseReduction: Boolean
        get() = false

    override val isConnected: StateFlow<Boolean> = _activeBackend
        .flatMapLatest { if (it == HybridBackend.CLOUD) cloudEngine.isConnected else nativeEngine.isConnected }
        .stateIn(scope, SharingStarted.Eagerly, false)

    override val isLocalInitializing: StateFlow<Boolean> = _activeBackend
        .flatMapLatest { if (it == HybridBackend.CLOUD) cloudEngine.isLocalInitializing else nativeEngine.isLocalInitializing }
        .stateIn(scope, SharingStarted.Eagerly, false)

    override val partialTranscript: StateFlow<String> = _activeBackend
        .flatMapLatest { if (it == HybridBackend.CLOUD) cloudEngine.partialTranscript else nativeEngine.partialTranscript }
        .stateIn(scope, SharingStarted.Eagerly, "")

    override val error: StateFlow<String?> = _activeBackend
        .flatMapLatest { if (it == HybridBackend.CLOUD) cloudEngine.error else nativeEngine.error }
        .stateIn(scope, SharingStarted.Eagerly, null)

    override val amplitude: StateFlow<Float> = _activeBackend
        .flatMapLatest { if (it == HybridBackend.CLOUD) cloudEngine.amplitude else nativeEngine.amplitude }
        .stateIn(scope, SharingStarted.Eagerly, 0f)

    val isUsingCloudBackend: Boolean
        get() = _activeBackend.value == HybridBackend.CLOUD

    /** Called every ~100 ms from LiveTranscriptionService with current noise/music state. */
    fun updateAcousticCondition(isHeavyNoiseOrMusic: Boolean) {
        if (!isRunning) return
        val transition = synchronized(switchLock) {
            controller.update(isHeavyNoiseOrMusic, hasCloudKey = apiKey.isNotBlank())
        } ?: return

        synchronized(switchLock) {
            if (!isRunning) return
            if (transition == HybridBackend.CLOUD) {
                Log.i(TAG, "Heavy noise/music detected -> escalating to Cloud (${cloudEngine.model})")
                nativeEngine.stop()
                cloudEngine.model = "gpt-realtime-2.1-mini"
                cloudEngine.start()
                _activeBackend.value = HybridBackend.CLOUD
            } else {
                Log.i(TAG, "Quiet room restored -> de-escalating to free Native SODA")
                cloudEngine.commitAudio()
                cloudEngine.stop()
                nativeEngine.start()
                _activeBackend.value = HybridBackend.NATIVE
            }
        }
    }

    override fun start() {
        synchronized(switchLock) {
            isRunning = true
            controller.reset()
            _activeBackend.value = HybridBackend.NATIVE
            cloudEngine.stop()
            nativeEngine.start()
        }
    }

    override fun sendAudio(pcm: ByteArray) {
        if (!isRunning) return
        activeEngine().sendAudio(pcm)
    }

    override fun commitAudio() {
        activeEngine().commitAudio()
    }

    override fun updateLiveText(newText: String) {
        activeEngine().updateLiveText(newText)
    }

    override fun clearLive() {
        nativeEngine.clearLive()
        cloudEngine.clearLive()
    }

    override fun stop() {
        synchronized(switchLock) {
            isRunning = false
            nativeEngine.stop()
            cloudEngine.stop()
            controller.reset()
            _activeBackend.value = HybridBackend.NATIVE
        }
    }

    override fun release() {
        stop()
    }
}

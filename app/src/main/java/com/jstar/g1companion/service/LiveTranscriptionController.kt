package com.jstar.g1companion.service

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.jstar.g1companion.audio.AudioTelemetrySnapshot
import com.jstar.g1companion.transcribe.TranscriberEngine
import com.jstar.g1companion.transcribe.TranscriberRegistry
import com.jstar.g1companion.service.LiveTranscriptionService
import com.jstar.g1companion.viewmodel.SettingsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

class LiveTranscriptionController(
    private val context: Context,
    private val scope: CoroutineScope,
    initialTranscriber: TranscriberEngine? = null
) {
    companion object {
        private const val TAG = "LiveTranscriptionController"
    }

    private var audioService: LiveTranscriptionService? = null
    private var isBound = false

    var transcriber: TranscriberEngine? = initialTranscriber
        set(value) {
            val prev = field
            field = value
            if (audioService?.transcriber === prev) {
                audioService?.transcriber = value
            }
        }

    var activeSource: MicLoopbackController.AudioSource = MicLoopbackController.AudioSource.PHONE
        set(value) {
            field = value
            if (audioService?.transcriber === transcriber) audioService?.activeSource = value
        }

    var mixedPrimary: MicLoopbackController.AudioSource = MicLoopbackController.AudioSource.PHONE
        set(value) {
            field = value
            if (audioService?.transcriber === transcriber) audioService?.mixedPrimary = value
        }

    var preferredBluetoothDeviceId: Int? = null
        set(value) {
            field = value
            if (audioService?.transcriber === transcriber) audioService?.preferredBluetoothDeviceId = value
        }

    var glassesMicFlow: Flow<ByteArray>? = null
        set(value) {
            field = value
            if (audioService?.transcriber === transcriber) audioService?.glassesMicFlow = value
        }

    var highPassEnabled = true
        set(value) {
            field = value
            if (audioService?.transcriber === transcriber) audioService?.highPassEnabled = value
        }

    var rnNoiseEnabled = true
        set(value) {
            field = value
            if (audioService?.transcriber === transcriber) audioService?.rnNoiseEnabled = value
        }

    var deepFilterEnabled = false
        set(value) {
            field = value
            if (audioService?.transcriber === transcriber) audioService?.deepFilterEnabled = value
        }

    var deepFilterStrength = 0.4f
        set(value) {
            field = value
            if (audioService?.transcriber === transcriber) audioService?.deepFilterStrength = value
        }

    var hardwareNSEnabled = true
        set(value) {
            field = value
            if (audioService?.transcriber === transcriber) audioService?.hardwareNSEnabled = value
        }

    var hardwareAGCEnabled = true
        set(value) {
            field = value
            if (audioService?.transcriber === transcriber) audioService?.hardwareAGCEnabled = value
        }

    var audioGain = 3.0f
        set(value) {
            field = value
            if (audioService?.transcriber === transcriber) audioService?.audioGain = value
        }

    var adaptiveMicGainEnabled = false
        set(value) {
            field = value
            if (audioService?.transcriber === transcriber) audioService?.adaptiveMicGainEnabled = value
        }

    var autoAdaptiveAudioEnabled = false
        set(value) {
            field = value
            if (audioService?.transcriber === transcriber) audioService?.autoAdaptiveAudioEnabled = value
        }

    var neuralAdaptiveAudioEnabled = false
        set(value) {
            field = value
            if (audioService?.transcriber === transcriber) audioService?.neuralAdaptiveAudioEnabled = value
        }

    var telemetryEnabled = false
        set(value) {
            field = value
            if (audioService?.transcriber === transcriber) audioService?.telemetryEnabled = value
        }


    private val _isListening = MutableStateFlow(false)
    val isListening = _isListening.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude = _amplitude.asStateFlow()

    private val _audioTelemetry = MutableStateFlow<AudioTelemetrySnapshot?>(null)
    val audioTelemetry = _audioTelemetry.asStateFlow()

    private val _isRecordingRawSample = MutableStateFlow(false)
    val isRecordingRawSample = _isRecordingRawSample.asStateFlow()

    private val _lastRawSampleName = MutableStateFlow<String?>(null)
    val lastRawSampleName = _lastRawSampleName.asStateFlow()

    fun toggleRawSampleRecording() {
        audioService?.toggleRawSampleRecording()
    }

    private fun syncConfigToService() {
        val service = audioService ?: return
        service.transcriber = transcriber
        service.activeSource = activeSource
        service.mixedPrimary = mixedPrimary
        service.preferredBluetoothDeviceId = preferredBluetoothDeviceId
        service.glassesMicFlow = glassesMicFlow
        service.highPassEnabled = highPassEnabled
        service.rnNoiseEnabled = rnNoiseEnabled
        service.deepFilterEnabled = deepFilterEnabled
        service.deepFilterStrength = deepFilterStrength
        service.hardwareNSEnabled = hardwareNSEnabled
        service.hardwareAGCEnabled = hardwareAGCEnabled
        service.audioGain = audioGain
        service.adaptiveMicGainEnabled = adaptiveMicGainEnabled
        service.autoAdaptiveAudioEnabled = autoAdaptiveAudioEnabled
        service.neuralAdaptiveAudioEnabled = neuralAdaptiveAudioEnabled
        service.telemetryEnabled = telemetryEnabled
    }

    // Collectors from the current binding; re-binding used to stack a second set on top.
    private val serviceCollectJobs = mutableListOf<Job>()

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as LiveTranscriptionService.LocalBinder
            audioService = binder.getService()
            isBound = true

            serviceCollectJobs.forEach { it.cancel() }
            serviceCollectJobs.clear()

            // Only push config on bind if nothing is currently actively listening
            if (audioService?.isListening?.value != true) {
                syncConfigToService()
            }

            serviceCollectJobs += scope.launch {
                audioService?.isListening?.collect { listening ->
                    _isListening.value = listening && (audioService?.transcriber === transcriber)
                }
            }
            serviceCollectJobs += scope.launch {
                audioService?.amplitude?.collect { amp ->
                    _amplitude.value = if (audioService?.transcriber === transcriber) amp else 0f
                }
            }
            serviceCollectJobs += scope.launch {
                audioService?.audioTelemetry?.collect { snap ->
                    _audioTelemetry.value = if (audioService?.transcriber === transcriber) snap else null
                }
            }
            serviceCollectJobs += scope.launch {
                audioService?.isRecordingRawSample?.collect { rec ->
                    _isRecordingRawSample.value = rec
                }
            }
            serviceCollectJobs += scope.launch {
                audioService?.lastRawSampleName?.collect { name ->
                    _lastRawSampleName.value = name
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceCollectJobs.forEach { it.cancel() }
            serviceCollectJobs.clear()
            audioService = null
            isBound = false
        }
    }

    init {
        val intent = Intent(context, LiveTranscriptionService::class.java)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
        context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    /**
     * Wires every audio-related settings flow into this controller and its transcriber registry.
     *
     * Both ViewModels carried an identical copy of these ten collectors, so a new knob had to be
     * added twice and the two copies had already started to drift.
     */
    fun bindAudioSettings(
        settings: SettingsViewModel,
        registry: TranscriberRegistry,
        scope: CoroutineScope,
        onVadSensitivityChanged: () -> Unit = {}
    ) {
        settings.audioGain.onEach { audioGain = it }.launchIn(scope)
        settings.isHighPassEnabled.onEach { highPassEnabled = it }.launchIn(scope)
        settings.isRNNoiseEnabled.onEach { rnNoiseEnabled = it }.launchIn(scope)
        settings.isDeepFilterEnabled.onEach { deepFilterEnabled = it }.launchIn(scope)
        settings.deepFilterStrength.onEach { deepFilterStrength = it }.launchIn(scope)
        settings.isHardwareNSEnabled.onEach { hardwareNSEnabled = it }.launchIn(scope)
        settings.isHardwareAGCEnabled.onEach { hardwareAGCEnabled = it }.launchIn(scope)
        settings.vadSensitivity.onEach { sensitivity ->
            registry.cloudWhisper.vadSensitivity = sensitivity
            registry.nativeSpeech.vadSensitivity = sensitivity
            onVadSensitivityChanged()
        }.launchIn(scope)
        settings.isCloudVadEnabled.onEach { enabled ->
            registry.cloudWhisper.isCloudVadEnabled = enabled
            registry.nativeSpeech.isCloudVadEnabled = enabled
        }.launchIn(scope)
    }

    fun startListening() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.e(TAG, "RECORD_AUDIO permission not granted")
            return
        }
        val service = audioService
        if (service == null) {
            Log.w(TAG, "LiveTranscriptionService not bound yet")
            return
        }
        if (service.isListening.value && service.transcriber !== transcriber) {
            service.stopListening()
        }
        syncConfigToService()
        service.startListening()
    }

    fun stopListening() {
        val service = audioService ?: return
        if (service.transcriber === transcriber) {
            service.stopListening()
        }
        _isListening.value = false
        _amplitude.value = 0f
    }

    fun release() {
        // LiveTranscriptionService is shared by the AI Assistant, Live Translate and Transcribe
        // controllers. Only the controller that currently owns the active transcriber may tear it
        // down - otherwise clearing a different mode's ViewModel killed an unrelated live session.
        val ownsService = audioService?.transcriber === transcriber
        if (ownsService) {
            stopListening()
        } else {
            _isListening.value = false
            _amplitude.value = 0f
        }
        if (isBound) {
            runCatching { context.unbindService(connection) }
            isBound = false
        }
        if (ownsService) {
            context.stopService(Intent(context, LiveTranscriptionService::class.java))
        }
        transcriber?.release()
    }
}

package com.jstar.g1companion.service

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.jstar.g1companion.service.AudioRecorderService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.launch
import java.io.File

class MicLoopbackController(
    private val context: Context,
    private val scope: CoroutineScope
) {
    enum class AudioSource { PHONE, GLASSES, BLUETOOTH, MIXED }

/**
 * Maps the app's audio-source enum onto the DSP library's public MicProfile.
 *
 * The library deliberately knows nothing about the glasses, so the wearable case becomes
 * WEARABLE_QUIET, which carries the quiet-mic gain calibration (64x ceiling, -72 dBFS gate).
 */
fun AudioSource.toMicProfile(): com.jstar.speechdsp.MicProfile = when (this) {
    AudioSource.PHONE -> com.jstar.speechdsp.MicProfile.PHONE
    AudioSource.GLASSES -> com.jstar.speechdsp.MicProfile.WEARABLE_QUIET
    AudioSource.BLUETOOTH -> com.jstar.speechdsp.MicProfile.BLUETOOTH
    AudioSource.MIXED -> com.jstar.speechdsp.MicProfile.MIXED
}

    private var audioService: AudioRecorderService? = null
    private var isBound = false

    var activeSource: AudioSource = AudioSource.PHONE
        set(value) {
            field = value
            audioService?.activeSource = value
        }

    var glassesMicFlow: Flow<ByteArray>? = null
        set(value) {
            field = value
            audioService?.glassesMicFlow = value
        }

    var highPassEnabled = true
        set(value) {
            field = value
            audioService?.highPassEnabled = value
        }

    var rnNoiseEnabled = true
        set(value) {
            field = value
            audioService?.rnNoiseEnabled = value
        }

    var deepFilterEnabled = false
        set(value) {
            field = value
            audioService?.deepFilterEnabled = value
        }

    var deepFilterStrength = 0.4f
        set(value) {
            field = value
            audioService?.deepFilterStrength = value
        }

    var hardwareNSEnabled = true
        set(value) {
            field = value
            audioService?.hardwareNSEnabled = value
        }

    var hardwareAGCEnabled = true
        set(value) {
            field = value
            audioService?.hardwareAGCEnabled = value
        }

    var yamnetThreshold = 0.1f
        set(value) {
            field = value
            audioService?.yamnetThreshold = value
        }

    var audioGain = 3.0f
        set(value) {
            field = value
            audioService?.audioGain = value
        }

    /** Quick Note playback uses natural gain + soft limiting instead of the ASR gain ladder. */
    var notePlaybackMode = false
        set(value) {
            field = value
            audioService?.notePlaybackMode = value
        }

    var adaptiveMicGainEnabled = false
        set(value) {
            field = value
            audioService?.adaptiveMicGainEnabled = value
        }

    private val _isRecording = MutableStateFlow(false)
    val isRecording = _isRecording.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude = _amplitude.asStateFlow()

    private val _detectedEvents = MutableStateFlow<List<Pair<String, Float>>>(emptyList())
    val detectedEvents = _detectedEvents.asStateFlow()

    // Controller-owned relay so a live note engine can subscribe even before the service binds.
    private val _pcmFrames = MutableSharedFlow<ByteArray>(
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val pcmFrames = _pcmFrames.asSharedFlow()

    private val voiceNotesDir by lazy {
        File(context.filesDir, "voice_notes").apply { if (!exists()) mkdirs() }
    }

    // Collectors from the current binding. Re-binding used to start a second set on top of the
    // first, so every value was delivered N times and frames were double-relayed.
    private val serviceCollectJobs = mutableListOf<Job>()

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as AudioRecorderService.LocalBinder
            audioService = binder.getService()
            isBound = true

            serviceCollectJobs.forEach { it.cancel() }
            serviceCollectJobs.clear()
            // Sync configurations to service
            audioService?.activeSource = activeSource
            audioService?.glassesMicFlow = glassesMicFlow
            audioService?.highPassEnabled = highPassEnabled
            audioService?.rnNoiseEnabled = rnNoiseEnabled
            audioService?.deepFilterEnabled = deepFilterEnabled
            audioService?.deepFilterStrength = deepFilterStrength
            audioService?.hardwareNSEnabled = hardwareNSEnabled
            audioService?.hardwareAGCEnabled = hardwareAGCEnabled
            audioService?.yamnetThreshold = yamnetThreshold
            audioService?.audioGain = audioGain
            audioService?.adaptiveMicGainEnabled = adaptiveMicGainEnabled
            audioService?.notePlaybackMode = notePlaybackMode

            // Observe service states
            serviceCollectJobs += scope.launch {
                audioService?.isRecording?.collect { _isRecording.value = it }
            }
            serviceCollectJobs += scope.launch {
                audioService?.amplitude?.collect { _amplitude.value = it }
            }
            serviceCollectJobs += scope.launch {
                audioService?.detectedEvents?.collect { _detectedEvents.value = it }
            }
            serviceCollectJobs += scope.launch {
                audioService?.pcmFrames?.collect { _pcmFrames.emit(it) }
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
        val intent = Intent(context, AudioRecorderService::class.java)
        // API 26+ requires startForegroundService for a service that promotes itself; a plain
        // startService there can be killed as soon as the app leaves the foreground.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
        context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    fun startRecording() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.e("MicLoopbackController", "RECORD_AUDIO permission not granted")
            return
        }
        audioService?.startRecording()
    }

    fun stopRecording() {
        audioService?.stopRecording()
    }

    /** Live processed PCM from the bound recorder, used by Quick Note live transcription. */
    // pcmFrames is the controller-owned relay above; it is safe to collect before service binding.

    fun getVoiceNotes(): List<File> {
        return voiceNotesDir.listFiles { file -> file.extension == "wav" }
            ?.toList()?.sortedByDescending { it.lastModified() } ?: emptyList()
    }

    fun deleteVoiceNote(file: File): Boolean {
        return if (file.exists()) file.delete() else false
    }

    fun renameVoiceNote(file: File, newName: String): File? {
        if (!file.exists()) return null
        val newFile = File(file.parentFile, "$newName.wav")
        return if (file.renameTo(newFile)) newFile else null
    }

    fun release() {
        stopRecording()
        if (isBound) {
            context.unbindService(connection)
            isBound = false
        }
        context.stopService(Intent(context, AudioRecorderService::class.java))
    }
}

/**
 * Maps the app's audio-source enum onto the DSP library's public `MicProfile`.
 *
 * The library deliberately knows nothing about the glasses, so the wearable case becomes
 * `WEARABLE_QUIET`, which carries the quiet-mic gain calibration (64x ceiling, -72 dBFS gate).
 */
fun MicLoopbackController.AudioSource.toMicProfile(): com.jstar.speechdsp.MicProfile = when (this) {
    MicLoopbackController.AudioSource.PHONE -> com.jstar.speechdsp.MicProfile.PHONE
    MicLoopbackController.AudioSource.GLASSES -> com.jstar.speechdsp.MicProfile.WEARABLE_QUIET
    MicLoopbackController.AudioSource.BLUETOOTH -> com.jstar.speechdsp.MicProfile.BLUETOOTH
    MicLoopbackController.AudioSource.MIXED -> com.jstar.speechdsp.MicProfile.MIXED
}
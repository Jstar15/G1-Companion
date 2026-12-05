package com.example.fahrplan.controller

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.fahrplan.transcribe.TranscriberEngine
import com.example.fahrplan.service.LiveTranscriptionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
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
            field = value
            audioService?.transcriber = value
        }

    var activeSource: MicLoopbackController.AudioSource = MicLoopbackController.AudioSource.PHONE
        set(value) {
            field = value
            audioService?.activeSource = value
        }

    var preferredBluetoothDeviceId: Int? = null
        set(value) {
            field = value
            audioService?.preferredBluetoothDeviceId = value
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

    var audioGain = 3.0f
        set(value) {
            field = value
            audioService?.audioGain = value
        }

    var adaptiveMicGainEnabled = false
        set(value) {
            field = value
            audioService?.adaptiveMicGainEnabled = value
        }

    private val _isListening = MutableStateFlow(false)
    val isListening = _isListening.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude = _amplitude.asStateFlow()

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as LiveTranscriptionService.LocalBinder
            audioService = binder.getService()
            isBound = true

            // Sync all configurations to the service
            audioService?.transcriber = transcriber
            audioService?.activeSource = activeSource
            audioService?.preferredBluetoothDeviceId = preferredBluetoothDeviceId
            audioService?.glassesMicFlow = glassesMicFlow
            audioService?.highPassEnabled = highPassEnabled
            audioService?.rnNoiseEnabled = rnNoiseEnabled
            audioService?.deepFilterEnabled = deepFilterEnabled
            audioService?.deepFilterStrength = deepFilterStrength
            audioService?.hardwareNSEnabled = hardwareNSEnabled
            audioService?.hardwareAGCEnabled = hardwareAGCEnabled
            audioService?.audioGain = audioGain
            audioService?.adaptiveMicGainEnabled = adaptiveMicGainEnabled

            scope.launch {
                audioService?.isListening?.collect { _isListening.value = it }
            }
            scope.launch {
                audioService?.amplitude?.collect { _amplitude.value = it }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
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

    fun startListening() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.e(TAG, "RECORD_AUDIO permission not granted")
            return
        }
        audioService?.startListening()
    }

    fun stopListening() {
        audioService?.stopListening()
    }

    fun release() {
        stopListening()
        if (isBound) {
            context.unbindService(connection)
            isBound = false
        }
        context.stopService(Intent(context, LiveTranscriptionService::class.java))
        transcriber?.release()
    }
}

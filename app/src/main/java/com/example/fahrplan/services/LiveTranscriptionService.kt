package com.example.fahrplan.service

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.fahrplan.cpp.Cpp
import com.example.fahrplan.transcribe.TranscriberEngine
import com.example.fahrplan.controller.MicLoopbackController
import com.example.fahrplan.utils.AdaptiveGainController
import com.example.fahrplan.utils.AudioCapturePipeline
import com.example.fahrplan.utils.AudioUtils
import com.example.fahrplan.utils.DeepFilterNetHelper
import com.example.fahrplan.utils.HighPassFilter
import com.example.fahrplan.utils.RNNoiseHelper
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlin.math.abs

class LiveTranscriptionService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): LiveTranscriptionService = this@LiveTranscriptionService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    companion object {
        private const val TAG = "LiveTranscribeService"
        private const val SAMPLE_RATE = 48_000
        private const val CHANNEL_MASK_IN = AudioFormat.CHANNEL_IN_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        private const val NOTIFICATION_ID = 102 // Different ID from AudioRecorderService
        private const val CHANNEL_ID = "LiveTranscriptionChannel"
    }

    // Passed in via binding
    var transcriber: TranscriberEngine? = null
    var activeSource: MicLoopbackController.AudioSource = MicLoopbackController.AudioSource.PHONE
    var preferredBluetoothDeviceId: Int? = null
    var glassesMicFlow: Flow<ByteArray>? = null
    var highPassEnabled = true
    var rnNoiseEnabled = true
    var deepFilterEnabled = false
    var deepFilterStrength = 0.4f
    var hardwareNSEnabled = true
    var hardwareAGCEnabled = true
    var audioGain = 3.0f
    var adaptiveMicGainEnabled = false

    val isListening = MutableStateFlow(false)
    val amplitude = MutableStateFlow(0f)

    private var listeningJob: Job? = null
    private var currentJobId = 0
    @Volatile private var audioRecord: AudioRecord? = null

    // --- Audio Focus Properties ---
    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                Log.i(TAG, "Audio focus lost permanently. Stopping transcription.")
                stopListening()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                Log.i(TAG, "Transient audio focus loss ignored; keeping transcription active.")
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                Log.d(TAG, "Audio focus gained.")
            }
        }
    }
    // ------------------------------

    private val recordingBufferSize: Int by lazy {
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_MASK_IN, ENCODING)
        if (minBuffer > 0) (minBuffer * 2).coerceAtLeast(4096) else 8192
    }

    private var isForegroundPromoted = false

    // Elevate to foreground immediately when the service starts
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        promoteToForeground()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder {
        // Also promote here just in case you are only calling bindService() from the UI
        promoteToForeground()
        return binder
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Live Transcription",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun promoteToForeground() {
        if (isForegroundPromoted) return

        createNotificationChannel()
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Live Transcription Active")
            .setContentText("Connection active")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now) // Update to your app's icon
            .setOngoing(true)
            .build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForegroundPromoted = true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start foreground service", e)
        }
    }

    private fun demoteFromForeground() {
        if (!isForegroundPromoted) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        isForegroundPromoted = false
    }

    private val audioPipeline by lazy { AudioCapturePipeline(this) }
    private val adaptiveGainController = AdaptiveGainController()

    private fun requestAudioFocus(): Boolean {
        return audioPipeline.requestAudioFocus(audioFocusChangeListener, transientExclusive = false)
    }

    private fun abandonAudioFocus() {
        audioPipeline.abandonAudioFocus(audioFocusChangeListener)
    }

    fun startListening() {
        if (isListening.value) {
            Log.d(TAG, "Already listening")
            return
        }

        if (transcriber == null) {
            Log.e(TAG, "Transcriber is not set. Cannot start listening.")
            return
        }

        // Removed promoteToForeground() from here

        if (!requestAudioFocus()) {
            Log.e(TAG, "Failed to gain audio focus.")
            return
        }

        listeningJob?.cancel()
        val jobId = ++currentJobId
        amplitude.value = 0f
        isListening.value = true

        // Ensure the web socket connects
        transcriber?.start()

        listeningJob = serviceScope.launch {
            when (activeSource) {
                MicLoopbackController.AudioSource.GLASSES -> listenFromGlasses(this, jobId)
                MicLoopbackController.AudioSource.BLUETOOTH -> listenFromPhone(this, jobId, useBluetoothHeadset = true)
                MicLoopbackController.AudioSource.PHONE -> listenFromPhone(this, jobId, useBluetoothHeadset = false)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun listenFromPhone(coroutineScope: CoroutineScope, jobId: Int, useBluetoothHeadset: Boolean = false) {
        val btDevice = if (useBluetoothHeadset) {
            audioPipeline.startBluetoothMic(preferredBluetoothDeviceId)
        } else {
            null
        }
        val isNative = transcriber is com.example.fahrplan.transcribe.NativeSpeechTranscriber
        if (isNative) {
            Log.i(TAG, "Native SpeechRecognizer active (bt=${btDevice?.productName ?: "none"})")
            val ampJob = serviceScope.launch {
                transcriber?.amplitude?.collect { amp ->
                    amplitude.value = amp
                }
            }
            try {
                while (isListening.value && coroutineScope.isActive) {
                    Thread.sleep(200)
                }
            } catch (e: InterruptedException) {
                // Stopped
            } finally {
                ampJob.cancel()
                if (useBluetoothHeadset) audioPipeline.stopBluetoothMic()
                if (currentJobId == jobId) {
                    transcriber?.commitAudio()
                    isListening.value = false
                }
            }
            return
        }

        var record: AudioRecord? = null
        val localHighPassFilter = HighPassFilter().apply { reset() }
        val localRnNoiseHelper = RNNoiseHelper().apply { reset() }
        val localDeepFilterHelper = DeepFilterNetHelper(this)

        try {
            record = audioPipeline.createAudioRecord(
                hardwareNSEnabled = hardwareNSEnabled,
                hardwareAGCEnabled = hardwareAGCEnabled,
                preferredDevice = btDevice,
                useCommunicationSource = useBluetoothHeadset && btDevice != null
            )

            if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord failed to initialize")
                if (currentJobId == jobId) isListening.value = false
                abandonAudioFocus()
                return
            }

            audioRecord = record

            val readBufferSize = recordingBufferSize.coerceAtLeast(4096).let { it - (it % 2) }
            val readBuffer = ByteArray(readBufferSize)

            record.startRecording()
            Log.i(TAG, "Live phone microphone started, streaming to Cloud Whisper...")

            while (isListening.value && coroutineScope.isActive) {
                val bytesRead = record.read(readBuffer, 0, readBuffer.size, AudioRecord.READ_BLOCKING)

                if (bytesRead <= 0) continue
                val validBytes = bytesRead - (bytesRead % 2)
                if (validBytes <= 0) continue

                val pcm = if (validBytes == readBuffer.size) readBuffer.copyOf() else readBuffer.copyOf(validBytes)
                
                // 1. High-Pass Filter Processing
                val hpfProcessed = if (highPassEnabled) localHighPassFilter.process(pcm) else pcm

                // 2. DeepFilterNet Processing
                val dfProcessed = if (deepFilterEnabled) {
                    runCatching { localDeepFilterHelper.process(hpfProcessed, deepFilterStrength) }.getOrElse { hpfProcessed }
                } else hpfProcessed

                // 3. RNNoise Processing
                val bypassNoiseReduction = transcriber?.shouldBypassNoiseReduction ?: false
                val noiseFreePcm = if (rnNoiseEnabled && !bypassNoiseReduction) {
                    runCatching { localRnNoiseHelper.process(dfProcessed) }.getOrElse { dfProcessed }
                } else dfProcessed

                val gain = if (adaptiveMicGainEnabled) {
                    adaptiveGainController.update(pcm, noiseFreePcm, true)
                } else {
                    audioGain
                }
                val processedPcm = AudioUtils.applyGain(noiseFreePcm, gain)

                transcriber?.sendAudio(processedPcm)
                calculateAmplitude(processedPcm)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Microphone recording error", e)
        } finally {
            runCatching { record?.stop() }
            runCatching { record?.release() }
            if (useBluetoothHeadset) audioPipeline.stopBluetoothMic()
            localRnNoiseHelper.release()
            localDeepFilterHelper.release()
            if (audioRecord === record) audioRecord = null
            if (currentJobId == jobId) {
                transcriber?.commitAudio()
                isListening.value = false
            }
        }
    }

    private suspend fun listenFromGlasses(coroutineScope: CoroutineScope, jobId: Int) {
        val flow = glassesMicFlow ?: return.also {
            if (currentJobId == jobId) isListening.value = false
            abandonAudioFocus()
        }

        var localDecoderState = 0L
        val localHighPassFilter = HighPassFilter().apply { reset() }
        val localRnNoiseHelper = RNNoiseHelper().apply { reset() }
        val localDeepFilterHelper = DeepFilterNetHelper(this)
        adaptiveGainController.reset(audioGain)
        adaptiveGainController.enabled = adaptiveMicGainEnabled
        if (adaptiveMicGainEnabled) adaptiveGainController.seedFromManualGain(audioGain)

        try {
            Log.i(TAG, "START GLASSES MICROPHONE (LC3 -> 48kHz PCM)")
            localDecoderState = Cpp.createLC3Decoder(SAMPLE_RATE)

            flow.takeWhile { isListening.value && coroutineScope.isActive }
                .collect { encodedData ->
                    val pcm = Cpp.decodeLC3(localDecoderState, encodedData, SAMPLE_RATE)
                    if (pcm == null || pcm.isEmpty()) return@collect

                    // 1. High-Pass Filter Processing
                    val hpfProcessed = if (highPassEnabled) localHighPassFilter.process(pcm) else pcm

                    // 2. DeepFilterNet Processing
                    val dfProcessed = if (deepFilterEnabled) {
                        runCatching { localDeepFilterHelper.process(hpfProcessed, deepFilterStrength) }.getOrElse { hpfProcessed }
                    } else hpfProcessed

                    // 3. RNNoise Processing
                    val noiseFreePcm = if (rnNoiseEnabled) {
                        runCatching { localRnNoiseHelper.process(dfProcessed) }.getOrElse { dfProcessed }
                    } else dfProcessed

                    val gain = if (adaptiveMicGainEnabled) {
                        adaptiveGainController.update(pcm, noiseFreePcm, true)
                    } else {
                        audioGain
                    }
                    val processedPcm = AudioUtils.applyGain(noiseFreePcm, gain)

                    transcriber?.sendAudio(processedPcm)
                    calculateAmplitude(processedPcm)
                }
        } catch (e: Exception) {
            Log.e(TAG, "Glasses microphone recording error", e)
        } finally {
            if (localDecoderState != 0L) {
                Cpp.destroyLC3Decoder(localDecoderState)
            }
            localRnNoiseHelper.release()
            localDeepFilterHelper.release()
            if (currentJobId == jobId) {
                transcriber?.commitAudio()
                isListening.value = false
            }
        }
    }

    private fun calculateAmplitude(pcm: ByteArray) {
        if (pcm.size < 2) return
        var max = 0
        for (i in 0 until pcm.size - 1 step 2) {
            val sample = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toInt()
            val value = abs(sample)
            if (value > max) max = value
        }
        amplitude.value = max / 32768.0f
    }

    fun stopListening() {
        if (!isListening.value) return
        isListening.value = false

        // Do NOT call demoteFromForeground() here!
        abandonAudioFocus()

        runCatching { audioRecord?.stop() }
        listeningJob?.cancel()
        listeningJob = null
        transcriber?.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopListening()

        // ONLY tear down the foreground state here
        demoteFromForeground()

        serviceScope.cancel()
    }
}
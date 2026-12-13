package com.example.fahrplan.service

import com.example.fahrplan.controller.MicLoopbackController

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import com.example.fahrplan.cpp.Cpp
import com.example.fahrplan.translator.AudioConverter
import com.example.fahrplan.utils.AdaptiveGainController
import com.example.fahrplan.utils.AudioCapturePipeline
import com.example.fahrplan.utils.AudioClassifierHelper
import com.example.fahrplan.utils.AudioUtils
import com.example.fahrplan.utils.DeepFilterNetHelper
import com.example.fahrplan.utils.HighPassFilter
import com.example.fahrplan.utils.RNNoiseHelper
import com.example.fahrplan.utils.WavUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.channels.BufferOverflow
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

class AudioRecorderService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): AudioRecorderService = this@AudioRecorderService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    companion object {
        private const val TAG = "AudioRecorderService"
        private const val SAMPLE_RATE = 48_000
        private const val CHANNEL_MASK_IN = AudioFormat.CHANNEL_IN_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        private const val NOTIFICATION_ID = 101
        private const val CHANNEL_ID = "AudioRecordChannel"
    }

    var activeSource: MicLoopbackController.AudioSource = MicLoopbackController.AudioSource.PHONE
    var glassesMicFlow: Flow<ByteArray>? = null
    var highPassEnabled = true
    var rnNoiseEnabled = true
    var deepFilterEnabled = false
    var deepFilterStrength = 0.4f
    var hardwareNSEnabled = true
    var hardwareAGCEnabled = true
    var yamnetThreshold = 0.1f
    var audioGain = 3.0f
    var adaptiveMicGainEnabled = false
    var notePlaybackMode = false

    val isRecording = MutableStateFlow(false)
    val amplitude = MutableStateFlow(0f)

    private val _detectedEvents = MutableStateFlow<List<Pair<String, Float>>>(emptyList())
    val detectedEvents = _detectedEvents.asStateFlow()

    /** Processed PCM, emitted while a note is recording so it can be transcribed live. */
    private val _pcmFrames = MutableSharedFlow<ByteArray>(
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val pcmFrames = _pcmFrames.asSharedFlow()

    private var recordingJob: Job? = null
    private var lc3DecoderState: Long = 0L

    @Volatile private var audioRecord: AudioRecord? = null

    private var audioClassifierHelper: AudioClassifierHelper? = null
    private var deepFilterNetHelper: DeepFilterNetHelper? = null
    private val rnNoiseHelper = RNNoiseHelper()
    private val highPassFilter = HighPassFilter()
    private val adaptiveGainController = AdaptiveGainController()

    // --- Audio Focus Properties ---
    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                Log.i(TAG, "Audio focus lost completely. Stopping recording.")
                stopRecording()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                Log.i(TAG, "Audio focus lost transiently (e.g., phone call). Stopping recording.")
                stopRecording()
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                Log.i(TAG, "Audio focus gained.")
            }
        }
    }
    // ------------------------------

    private val voiceNotesDir by lazy {
        File(filesDir, "voice_notes").apply { if (!exists()) mkdirs() }
    }
    private val tempPcmFile by lazy { File(cacheDir, "temp_recording.pcm") }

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
                "Voice Notes Recording",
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
            .setContentTitle("Voice Note Service")
            .setContentText("Connection active")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now) // Replace with your app's drawable
            .setOngoing(true)
            .build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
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

    private fun requestAudioFocus(): Boolean {
        return audioPipeline.requestAudioFocus(audioFocusChangeListener, transientExclusive = true)
    }

    private fun abandonAudioFocus() {
        audioPipeline.abandonAudioFocus(audioFocusChangeListener)
    }

    fun startRecording() {
        if (isRecording.value) {
            Log.d(TAG, "Already recording")
            return
        }

        // Request Audio Focus before taking over the microphone
        if (!requestAudioFocus()) {
            Log.e(TAG, "Failed to gain audio focus. Cannot start recording.")
            return
        }

        recordingJob?.cancel()
        recordingJob = null
        highPassFilter.reset()
        rnNoiseHelper.reset()
        adaptiveGainController.reset(audioGain)
        adaptiveGainController.enabled = adaptiveMicGainEnabled
        if (adaptiveMicGainEnabled) adaptiveGainController.seedFromManualGain(audioGain)

        audioClassifierHelper?.release()
        audioClassifierHelper = AudioClassifierHelper(this).apply {
            classificationThreshold = yamnetThreshold
        }
        
        deepFilterNetHelper?.release()
        deepFilterNetHelper = DeepFilterNetHelper(this)
        
        _detectedEvents.value = emptyList()

        amplitude.value = 0f
        isRecording.value = true

        runCatching {
            if (tempPcmFile.exists()) tempPcmFile.delete()
        }.onFailure { Log.e(TAG, "Unable to delete old recording", it) }

        recordingJob = serviceScope.launch {
            if (activeSource == MicLoopbackController.AudioSource.GLASSES) {
                recordFromGlasses(this)
            } else {
                recordFromPhone(this)
            }

            if (tempPcmFile.exists() && tempPcmFile.length() > 0) {
                val timestamp = System.currentTimeMillis()
                val wavFile = File(voiceNotesDir, "Recording_$timestamp.wav")
                WavUtils.writeWavHeader(tempPcmFile, wavFile, SAMPLE_RATE)
                tempPcmFile.delete()
                Log.i(TAG, "Saved recording to ${wavFile.absolutePath}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun recordFromPhone(coroutineScope: CoroutineScope) {
        var totalPcmBytes = 0L
        var readIterations = 0

        adaptiveGainController.reset(audioGain)
        adaptiveGainController.enabled = adaptiveMicGainEnabled
        if (adaptiveMicGainEnabled) adaptiveGainController.seedFromManualGain(audioGain)

        // Buffer for classification (1 second at 48kHz = 48000 samples = 96000 bytes)
        val classificationBufferSamples = SAMPLE_RATE 
        val classificationPcmBuffer = FloatArray(classificationBufferSamples)
        var classificationSampleIndex = 0

        try {
            Log.i(TAG, "START PHONE MICROPHONE: sampleRate=$SAMPLE_RATE buffer=$recordingBufferSize")

            val record = audioPipeline.createAudioRecord(hardwareNSEnabled, hardwareAGCEnabled)
            if (record == null) {
                Log.e(TAG, "AudioRecord failed to initialize")
                isRecording.value = false
                abandonAudioFocus()
                return
            }

            audioRecord = record

            val readBufferSize = recordingBufferSize.coerceAtLeast(4096).let { it - (it % 2) }
            val readBuffer = ByteArray(readBufferSize)

            record.startRecording()

            FileOutputStream(tempPcmFile).use { fos ->
                while (isRecording.value && coroutineScope.isActive) {
                    val bytesRead = record.read(readBuffer, 0, readBuffer.size, AudioRecord.READ_BLOCKING)
                    if (bytesRead < 0) break
                    if (bytesRead == 0) continue

                    readIterations++
                    val validBytes = bytesRead - (bytesRead % 2)
                    if (validBytes <= 0) continue

                    val pcm = if (validBytes == readBuffer.size) readBuffer.copyOf() else readBuffer.copyOf(validBytes)
                    
                    // 1. High-Pass Filter Processing
                    val hpfProcessed = if (highPassEnabled) highPassFilter.process(pcm) else pcm

                    // 2. DeepFilterNet Processing
                    val dfProcessed = if (deepFilterEnabled) {
                        Log.v(TAG, "DF-IN: ${hpfProcessed.size} bytes")
                        val result = runCatching { deepFilterNetHelper?.process(hpfProcessed, deepFilterStrength) ?: hpfProcessed }.getOrElse { hpfProcessed }
                        Log.v(TAG, "DF-OUT: ${result.size} bytes")
                        result
                    } else hpfProcessed

                    // 3. RNNoise Processing
                    val noiseFreePcm = if (rnNoiseEnabled) {
                        Log.v(TAG, "RN-IN: ${dfProcessed.size} bytes")
                        val result = runCatching { rnNoiseHelper.process(dfProcessed) }.getOrElse { dfProcessed }
                        Log.v(TAG, "RN-OUT: ${result.size} bytes")
                        result
                    } else dfProcessed

                    val gain = if (adaptiveMicGainEnabled) {
                        adaptiveGainController.update(pcm, noiseFreePcm, true)
                    } else {
                        audioGain
                    }
                    val processedPcm = if (notePlaybackMode) {
                        AudioUtils.applyGainSoftLimit(noiseFreePcm, gain)
                    } else {
                        AudioUtils.applyGain(noiseFreePcm, gain)
                    }

                    fos.write(processedPcm)
                    _pcmFrames.tryEmit(processedPcm)
                    totalPcmBytes += processedPcm.size.toLong()
                    calculateAmplitude(processedPcm)

                    // Audio Classification Logic - Optimized
                    val pcmFloats = AudioConverter.pcmToFloat(pcm)
                    val remaining = classificationBufferSamples - classificationSampleIndex
                    val toCopy = minOf(pcmFloats.size, remaining)
                    
                    System.arraycopy(pcmFloats, 0, classificationPcmBuffer, classificationSampleIndex, toCopy)
                    classificationSampleIndex += toCopy

                    if (classificationSampleIndex >= classificationBufferSamples) {
                        val inputForClassifier = AudioConverter.resample48To16(classificationPcmBuffer)
                        val results = audioClassifierHelper?.classify(inputForClassifier) ?: emptyList()
                        _detectedEvents.value = results
                        classificationSampleIndex = 0
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Phone microphone recording error", e)
        } finally {
            runCatching { audioRecord?.stop() }
            runCatching { audioRecord?.release() }
            audioRecord = null
            isRecording.value = false
        }
    }

    private suspend fun recordFromGlasses(coroutineScope: CoroutineScope) {
        val flow = glassesMicFlow ?: return.also {
            Log.e(TAG, "Glasses mic flow not provided")
            isRecording.value = false
            abandonAudioFocus()
        }

        var totalPcmBytes = 0L

        adaptiveGainController.reset(audioGain)
        adaptiveGainController.enabled = adaptiveMicGainEnabled
        if (adaptiveMicGainEnabled) adaptiveGainController.seedFromManualGain(audioGain)

        // Buffer for classification
        val classificationBufferSamples = SAMPLE_RATE
        val classificationPcmBuffer = FloatArray(classificationBufferSamples)
        var classificationSampleIndex = 0

        try {
            Log.i(TAG, "START GLASSES MICROPHONE (LC3 DECODE)")
            lc3DecoderState = Cpp.createLC3Decoder(SAMPLE_RATE)

            FileOutputStream(tempPcmFile).use { fos ->
                flow.takeWhile { isRecording.value && coroutineScope.isActive }
                    .collect { encodedData ->
                        val pcm = Cpp.decodeLC3(lc3DecoderState, encodedData, SAMPLE_RATE)
                        if (pcm == null || pcm.isEmpty()) return@collect

                        // 1. High-Pass Filter Processing
                        val hpfProcessed = if (highPassEnabled) highPassFilter.process(pcm) else pcm

                        // 2. DeepFilterNet Processing
                        val dfProcessed = if (deepFilterEnabled) {
                            runCatching { deepFilterNetHelper?.process(hpfProcessed, deepFilterStrength) ?: hpfProcessed }.getOrElse { hpfProcessed }
                        } else hpfProcessed

                        // 3. RNNoise Processing
                        val noiseFreePcm = if (rnNoiseEnabled) {
                            runCatching { rnNoiseHelper.process(dfProcessed) }.getOrElse { dfProcessed }
                        } else dfProcessed

                        val gain = if (adaptiveMicGainEnabled) {
                            adaptiveGainController.update(pcm, noiseFreePcm, true)
                        } else {
                            audioGain
                        }
                        val processedPcm = if (notePlaybackMode) {
                            AudioUtils.applyGainSoftLimit(noiseFreePcm, gain)
                        } else {
                            AudioUtils.applyGain(noiseFreePcm, gain)
                        }

                        fos.write(processedPcm)
                        _pcmFrames.tryEmit(processedPcm)
                        totalPcmBytes += processedPcm.size.toLong()
                        calculateAmplitude(processedPcm)

                        // Audio Classification Logic - Optimized
                        val pcmFloats = AudioConverter.pcmToFloat(pcm)
                        val remaining = classificationBufferSamples - classificationSampleIndex
                        val toCopy = minOf(pcmFloats.size, remaining)

                        System.arraycopy(pcmFloats, 0, classificationPcmBuffer, classificationSampleIndex, toCopy)
                        classificationSampleIndex += toCopy

                        if (classificationSampleIndex >= classificationBufferSamples) {
                            val inputForClassifier = AudioConverter.resample48To16(classificationPcmBuffer)
                            val results = audioClassifierHelper?.classify(inputForClassifier) ?: emptyList()
                            _detectedEvents.value = results
                            classificationSampleIndex = 0
                        }
                    }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Glasses microphone recording error", e)
        } finally {
            if (lc3DecoderState != 0L) {
                Cpp.destroyLC3Decoder(lc3DecoderState)
                lc3DecoderState = 0L
            }
            isRecording.value = false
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

    fun stopRecording() {
        if (!isRecording.value) return
        isRecording.value = false

        abandonAudioFocus()

        runCatching { audioRecord?.stop() }
        recordingJob?.cancel()
        recordingJob = null
    }

    override fun onDestroy() {
        super.onDestroy()
        stopRecording()

        // ONLY tear down the foreground state here
        demoteFromForeground()

        serviceScope.cancel()
        runCatching { rnNoiseHelper.release() }
        runCatching { audioClassifierHelper?.release() }
        runCatching { deepFilterNetHelper?.release() }
    }
}
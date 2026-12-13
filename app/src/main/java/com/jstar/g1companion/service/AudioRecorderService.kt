package com.jstar.g1companion.service

import com.jstar.g1companion.service.MicLoopbackController

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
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
import com.jstar.g1companion.cpp.Cpp
import com.jstar.g1companion.translator.AudioConverter
import com.jstar.g1companion.utils.AdaptiveGainController
import com.jstar.g1companion.utils.AudioCapturePipeline
import com.jstar.g1companion.utils.AudioClassifierHelper
import com.jstar.g1companion.utils.AudioUtils
import com.jstar.g1companion.utils.DeepFilterNetHelper
import com.jstar.g1companion.utils.HighPassFilter
import com.jstar.g1companion.utils.RNNoiseHelper
import com.jstar.g1companion.utils.WavUtils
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

    private fun promoteToForeground() {
        if (isForegroundPromoted) return
        isForegroundPromoted = ForegroundServiceHelper.promote(
            service = this,
            channelId = CHANNEL_ID,
            channelName = "Voice Notes Recording",
            notificationId = NOTIFICATION_ID,
            title = "Voice Note Service",
            text = "Connection active"
        )
    }

    private fun demoteFromForeground() {
        if (!isForegroundPromoted) return
        ForegroundServiceHelper.demote(this)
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

        val previousJob = recordingJob
        recordingJob = serviceScope.launch {
            // Wait for the previous capture to finish. It still owns the AudioRecord, the temp PCM
            // file and the native helpers, so resetting them underneath it was a use-after-free.
            runCatching { previousJob?.cancelAndJoin() }
            // Only now may this session claim the flag. The previous capture's `finally` sets
            // isRecording = false, so setting it true before the join switched the new loop off
            // before it read a single frame and produced a 0-byte recording.
            if (!isActive) return@launch
            isRecording.value = true
            prepareAndRecord(this)
        }
    }

    private suspend fun prepareAndRecord(scope: CoroutineScope) {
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

        runCatching {
            if (tempPcmFile.exists()) tempPcmFile.delete()
        }.onFailure { Log.e(TAG, "Unable to delete old recording", it) }

        if (activeSource == MicLoopbackController.AudioSource.GLASSES) {
            recordFromGlasses(scope)
        } else {
            recordFromPhone(scope)
        }

        if (tempPcmFile.exists() && tempPcmFile.length() > 0) {
            val timestamp = System.currentTimeMillis()
            val wavFile = File(voiceNotesDir, "Recording_$timestamp.wav")
            WavUtils.writeWavHeader(tempPcmFile, wavFile, SAMPLE_RATE)
            tempPcmFile.delete()
            Log.i(TAG, "Saved recording to ${wavFile.absolutePath}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun recordFromPhone(coroutineScope: CoroutineScope) {
        adaptiveGainController.reset(audioGain)
        adaptiveGainController.enabled = adaptiveMicGainEnabled
        if (adaptiveMicGainEnabled) adaptiveGainController.seedFromManualGain(audioGain)

        // Buffer for classification (1 second at 48kHz = 48000 samples = 96000 bytes)
        val classificationPcmBuffer = FloatArray(SAMPLE_RATE)
        val frameState = FrameState()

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

                    val validBytes = bytesRead - (bytesRead % 2)
                    if (validBytes <= 0) continue

                    val pcm = if (validBytes == readBuffer.size) readBuffer.copyOf() else readBuffer.copyOf(validBytes)
                    processAndWriteFrame(pcm, fos, classificationPcmBuffer, frameState)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Phone microphone recording error", e)
        } finally {
            runCatching { audioRecord?.stop() }
            runCatching { audioRecord?.release() }
            audioPipeline.releaseAudioEffects()
            audioRecord = null
            isRecording.value = false
        }
    }

    /** Mutable per-session state for [processAndWriteFrame]. */
    private class FrameState(var classificationSampleIndex: Int = 0)

    /**
     * Runs the shared per-frame DSP chain plus YAMNet classification and writes the processed PCM.
     *
     * `recordFromPhone` and `recordFromGlasses` each carried a 45-line copy of this, and the copies
     * had already drifted (only the phone path logged the DF stage).
     */
    private fun processAndWriteFrame(
        pcm: ByteArray,
        fos: FileOutputStream,
        classificationPcmBuffer: FloatArray,
        state: FrameState
    ) {
        // 1. High-Pass Filter Processing
        val hpfProcessed = if (highPassEnabled) highPassFilter.process(pcm) else pcm

        // 2. DeepFilterNet Processing
        val dfProcessed = if (deepFilterEnabled) {
            runCatching { deepFilterNetHelper?.process(hpfProcessed, deepFilterStrength) ?: hpfProcessed }
                .getOrElse { hpfProcessed }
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
        // Quick Note keeps the proven natural playback gain (addade8): soft knee above 0.7 FS and
        // never the 64x ASR gain ladder.
        val processedPcm = if (notePlaybackMode) {
            AudioUtils.applyGainSoftLimit(noiseFreePcm, gain)
        } else {
            AudioUtils.applyGain(noiseFreePcm, gain)
        }

        fos.write(processedPcm)
        _pcmFrames.tryEmit(processedPcm)
        calculateAmplitude(processedPcm)

        // Audio Classification Logic - Optimized
        val pcmFloats = AudioConverter.pcmToFloat(pcm)
        val remaining = classificationPcmBuffer.size - state.classificationSampleIndex
        val toCopy = minOf(pcmFloats.size, remaining)
        System.arraycopy(pcmFloats, 0, classificationPcmBuffer, state.classificationSampleIndex, toCopy)
        state.classificationSampleIndex += toCopy

        if (state.classificationSampleIndex >= classificationPcmBuffer.size) {
            val inputForClassifier = AudioConverter.resample48To16(classificationPcmBuffer)
            val results = audioClassifierHelper?.classify(inputForClassifier) ?: emptyList()
            _detectedEvents.value = results
            state.classificationSampleIndex = 0
        }
    }

    private suspend fun recordFromGlasses(coroutineScope: CoroutineScope) {
        val flow = glassesMicFlow ?: return.also {
            Log.e(TAG, "Glasses mic flow not provided")
            isRecording.value = false
            abandonAudioFocus()
        }

        adaptiveGainController.reset(audioGain)
        adaptiveGainController.enabled = adaptiveMicGainEnabled
        if (adaptiveMicGainEnabled) adaptiveGainController.seedFromManualGain(audioGain)

        // Buffer for classification
        val classificationPcmBuffer = FloatArray(SAMPLE_RATE)
        val frameState = FrameState()

        try {
            Log.i(TAG, "START GLASSES MICROPHONE (LC3 DECODE)")
            lc3DecoderState = Cpp.createLC3Decoder(SAMPLE_RATE)

            FileOutputStream(tempPcmFile).use { fos ->
                flow.takeWhile { isRecording.value && coroutineScope.isActive }
                    .collect { encodedData ->
                        val pcm = Cpp.decodeLC3(lc3DecoderState, encodedData, SAMPLE_RATE)
                        if (pcm == null || pcm.isEmpty()) return@collect
                        processAndWriteFrame(pcm, fos, classificationPcmBuffer, frameState)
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
        amplitude.value = AudioUtils.computePeakAmplitude(pcm)
    }

    fun stopRecording() {
        val job = recordingJob
        // The flag alone is not enough: a start can be in flight (its coroutine is still joining the
        // previous capture), and returning early there left a session that then started recording
        // after the user had already pressed stop.
        if (!isRecording.value && job?.isActive != true) return
        isRecording.value = false

        abandonAudioFocus()

        runCatching { audioRecord?.stop() }
        // Keep the reference: this coroutine still owns the AudioRecord and the native helpers, so
        // startRecording()/onDestroy() must be able to join it. Nulling it here let the next session
        // tear those objects down underneath the old one.
        job?.cancel()
    }

    override fun onDestroy() {
        super.onDestroy()
        isRecording.value = false
        abandonAudioFocus()
        val job = recordingJob
        recordingJob = null

        // ONLY tear down the foreground state here
        demoteFromForeground()

        // The capture coroutine still owns the AudioRecord and the native helpers, so release
        // them only after it has finished. serviceScope.cancel() alone left them running.
        serviceScope.launch {
            runCatching { job?.cancelAndJoin() }
            runCatching { audioRecord?.stop() }
            runCatching { audioRecord?.release() }
            audioRecord = null
            runCatching { audioPipeline.releaseAudioEffects() }
            runCatching { rnNoiseHelper.release() }
            runCatching { audioClassifierHelper?.release() }
            runCatching { deepFilterNetHelper?.release() }
            serviceScope.cancel()
        }
    }
}

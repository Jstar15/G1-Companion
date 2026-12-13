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
import com.example.fahrplan.audio.AudioEnvironmentMode
import com.example.fahrplan.audio.AudioTelemetrySnapshot
import com.example.fahrplan.audio.AutoAudioEnvironmentEngine
import com.example.fahrplan.audio.CausalDereverbFilter
import com.example.fahrplan.audio.DspTargetProfile
import com.example.fahrplan.audio.NeuralAdaptiveAudioEngine
import com.example.fahrplan.audio.RawAudioSideTap
import com.example.fahrplan.audio.RawWavRecorder
import com.example.fahrplan.audio.SpeechGatedGainController
import com.example.fahrplan.audio.VocalPresenceEqFilter
import com.example.fahrplan.audio.YamnetScores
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

        /** ~1 s of consecutive failed reads before we give up on a dead AudioRecord (10 ms apart). */
        private const val MAX_CONSECUTIVE_READ_ERRORS = 100
    }

    // Passed in via binding
    var transcriber: TranscriberEngine? = null
    var activeSource: MicLoopbackController.AudioSource = MicLoopbackController.AudioSource.PHONE
    var mixedPrimary: MicLoopbackController.AudioSource = MicLoopbackController.AudioSource.PHONE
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
    @Volatile var autoAdaptiveAudioEnabled = false
    @Volatile var neuralAdaptiveAudioEnabled = false
    @Volatile var telemetryEnabled = false

    val isListening = MutableStateFlow(false)
    val amplitude = MutableStateFlow(0f)
    val audioTelemetry = MutableStateFlow<AudioTelemetrySnapshot?>(null)
    val isRecordingRawSample = MutableStateFlow(false)
    val lastRawSampleName = MutableStateFlow<String?>(null)

    private val rawWavRecorder by lazy { RawWavRecorder(applicationContext) }
    private val autoEnvEngine = AutoAudioEnvironmentEngine()
    private val dereverbFilter = CausalDereverbFilter()
    private val vocalEqFilter = VocalPresenceEqFilter()
    private var neuralEnvEngine: NeuralAdaptiveAudioEngine? = null

    private fun getOrCreateNeuralEngine(): NeuralAdaptiveAudioEngine {
        return neuralEnvEngine ?: NeuralAdaptiveAudioEngine(applicationContext).also {
            neuralEnvEngine = it
        }
    }

    private val speechGatedAgc = SpeechGatedGainController()
    @Volatile private var latestYamnet = YamnetScores()
    @Volatile private var latestNoiseFloorDb = -55f
    @Volatile private var lastSpeechDetectedMs = 0L
    @Volatile private var lastTelemetryEmitMs = 0L
    @Volatile private var lastFrameTimeMs = 0L

    private var listeningJob: Job? = null
    private var currentJobId = 0
    @Volatile private var audioRecord: AudioRecord? = null

    // --- Audio Focus Properties ---
    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                // A recorder does not need audio focus to capture, so another app claiming focus
                // must NOT end a live session. This used to call stopListening() unconditionally,
                // which killed phone-mic transcription whenever anything else grabbed focus
                // (calls, assistant, navigation prompts, Even AI speech through the glasses).
                // Only the user stops transcription now.
                Log.i(TAG, "Audio focus lost permanently; ignoring and keeping transcription active.")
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
                MicLoopbackController.AudioSource.MIXED -> listenFromMixed(this, jobId)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun listenFromPhone(
        coroutineScope: CoroutineScope,
        jobId: Int,
        useBluetoothHeadset: Boolean = false,
        mixBus: com.example.fahrplan.audio.PcmMixBus? = null
    ) {
        val btDevice = if (useBluetoothHeadset) {
            audioPipeline.startBluetoothMic(preferredBluetoothDeviceId)
        } else {
            null
        }
        val nativeEngine = transcriber as? com.example.fahrplan.transcribe.NativeSpeechTranscriber
        val isNativeBypass = nativeEngine != null && !nativeEngine.useExternalAudioPipe
        if (isNativeBypass) {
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
            val bypassHwFx = autoAdaptiveAudioEnabled && neuralAdaptiveAudioEnabled
            record = audioPipeline.createAudioRecord(
                hardwareNSEnabled = if (bypassHwFx) false else hardwareNSEnabled,
                hardwareAGCEnabled = if (bypassHwFx) false else hardwareAGCEnabled,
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
            val sideTap = startSideTapIfNeeded(coroutineScope, activeSource)

            record.startRecording()
            Log.i(TAG, "Live phone microphone started, streaming to Cloud Whisper...")

            try {
                var consecutiveReadErrors = 0
                while (isListening.value && coroutineScope.isActive) {
                    val bytesRead = record.read(readBuffer, 0, readBuffer.size, AudioRecord.READ_BLOCKING)

                    if (bytesRead <= 0) {
                        // A negative code means the AudioRecord was invalidated (route torn down by a
                        // Bluetooth/G1 connect or SCO renegotiation). The old code just `continue`d,
                        // which spun forever on a dead record: audio went silent while the UI still
                        // claimed to be listening. Fail honestly instead of starving silently.
                        if (bytesRead < 0) {
                            consecutiveReadErrors++
                            if (consecutiveReadErrors == 1) {
                                Log.e(
                                    TAG,
                                    "AudioRecord.read error code=$bytesRead " +
                                        "(deadObject=${bytesRead == AudioRecord.ERROR_DEAD_OBJECT})"
                                )
                            }
                            if (consecutiveReadErrors >= MAX_CONSECUTIVE_READ_ERRORS) {
                                Log.e(TAG, "AudioRecord stalled after $consecutiveReadErrors errors; stopping capture")
                                break
                            }
                            Thread.sleep(10L)
                        }
                        continue
                    }
                    consecutiveReadErrors = 0
                    val validBytes = bytesRead - (bytesRead % 2)
                    if (validBytes <= 0) continue

                    val pcm = if (validBytes == readBuffer.size) readBuffer.copyOf() else readBuffer.copyOf(validBytes)
                    val processedPcm = processPcmFrame(
                        rawPcm = pcm,
                        source = activeSource,
                        sideTap = sideTap,
                        localHighPassFilter = localHighPassFilter,
                        localDeepFilterHelper = localDeepFilterHelper,
                        localRnNoiseHelper = localRnNoiseHelper,
                        allowBypassRnNoise = transcriber?.shouldBypassNoiseReduction ?: false
                    )

                    dispatchProcessedAudio(mixBus?.mix(processedPcm) ?: processedPcm)
                    calculateAmplitude(processedPcm)
                }
            } finally {
                sideTap?.stop()
                audioTelemetry.value = null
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

    /**
     * Experimental mixed capture: the phone/BT mic is the primary clock and the G1 BLE mic is summed
     * into the same mono stream. If the glasses are unavailable we fall back to the primary mic.
     */
    private suspend fun listenFromMixed(coroutineScope: CoroutineScope, jobId: Int) {
        val flow = glassesMicFlow
        Log.i(TAG, "START MIXED primary=$mixedPrimary glasses=${flow != null}")
        if (flow == null) {
            Log.i(TAG, "MIXED requested without glasses stream; falling back to primary mic")
            listenFromPhone(
                coroutineScope,
                jobId,
                useBluetoothHeadset = mixedPrimary == MicLoopbackController.AudioSource.BLUETOOTH
            )
            return
        }

        val mixBus = com.example.fahrplan.audio.PcmMixBus(secondaryGain = 8.0f)
        var decoderState = 0L
        val secondaryJob = coroutineScope.launch {
            try {
                decoderState = Cpp.createLC3Decoder(SAMPLE_RATE)
                var packets = 0
                flow.takeWhile { isListening.value && coroutineScope.isActive }
                    .collect { encoded ->
                        val pcm = Cpp.decodeLC3(decoderState, encoded, SAMPLE_RATE)
                        if (pcm != null && pcm.isNotEmpty()) {
                            packets++
                            mixBus.addSecondary(pcm)
                            if (packets == 1 || packets % 25 == 0) {
                                Log.i(TAG, "MIXED secondary packets=$packets")
                            }
                        }
                    }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    Log.e(TAG, "Mixed glasses stream failed", e)
                }
            } finally {
                if (decoderState != 0L) Cpp.destroyLC3Decoder(decoderState)
            }
        }

        try {
            listenFromPhone(
                coroutineScope,
                jobId,
                useBluetoothHeadset = mixedPrimary == MicLoopbackController.AudioSource.BLUETOOTH,
                mixBus = mixBus
            )
        } finally {
            secondaryJob.cancel()
            // The secondary job owns the LC3 decoder and destroys it in its own finally. Do not
            // destroy it again here: that double-free aborts liblc3 (SIGABRT).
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
            val sideTap = startSideTapIfNeeded(coroutineScope, MicLoopbackController.AudioSource.GLASSES)

            try {
                var decoded = 0
                var lastMicLogMs = System.currentTimeMillis()
                flow.takeWhile { isListening.value && coroutineScope.isActive }
                    .collect { encodedData ->
                        decoded++
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastMicLogMs >= 5_000L) {
                            // Producer vs consumer counter: distinguishes "glasses stopped sending"
                            // from "we stopped draining" when live audio appears to stall.
                            Log.i(
                                TAG,
                                "MIC RX seen=${com.example.fahrplan.core.G1Device.micPacketsSeen.get()} decoded=$decoded"
                            )
                            lastMicLogMs = nowMs
                        }
                        val pcm = Cpp.decodeLC3(localDecoderState, encodedData, SAMPLE_RATE)
                        if (pcm == null || pcm.isEmpty()) return@collect

                        val processedPcm = processPcmFrame(
                            rawPcm = pcm,
                            source = MicLoopbackController.AudioSource.GLASSES,
                            sideTap = sideTap,
                            localHighPassFilter = localHighPassFilter,
                            localDeepFilterHelper = localDeepFilterHelper,
                            localRnNoiseHelper = localRnNoiseHelper,
                            allowBypassRnNoise = false
                        )

                        dispatchProcessedAudio(processedPcm)
                        calculateAmplitude(processedPcm)
                    }
            } finally {
                sideTap?.stop()
                audioTelemetry.value = null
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

    private fun startSideTapIfNeeded(
        scope: CoroutineScope,
        source: MicLoopbackController.AudioSource
    ): RawAudioSideTap? {
        autoEnvEngine.reset()
        dereverbFilter.reset()
        vocalEqFilter.reset()
        if (autoAdaptiveAudioEnabled && neuralAdaptiveAudioEnabled) {
            getOrCreateNeuralEngine().reset(source)
        }
        speechGatedAgc.reset(source)
        latestYamnet = YamnetScores()
        latestNoiseFloorDb = -55f
        lastTelemetryEmitMs = 0L
        lastFrameTimeMs = System.currentTimeMillis()
        if (!autoAdaptiveAudioEnabled && !telemetryEnabled) return null
        return RawAudioSideTap(this, scope) { yamnet, noiseFloorDb ->
            latestYamnet = yamnet
            latestNoiseFloorDb = noiseFloorDb
            if (autoAdaptiveAudioEnabled) {
                autoEnvEngine.update(yamnet, noiseFloorDb, speechGatedAgc.lastOverFilterBackoff)
            }
        }.also { it.start() }
    }

    private fun processPcmFrame(
        rawPcm: ByteArray,
        source: MicLoopbackController.AudioSource,
        sideTap: RawAudioSideTap?,
        localHighPassFilter: HighPassFilter,
        localDeepFilterHelper: DeepFilterNetHelper,
        localRnNoiseHelper: RNNoiseHelper,
        allowBypassRnNoise: Boolean
    ): ByteArray {
        val autoOn = autoAdaptiveAudioEnabled
        val devOn = telemetryEnabled
        if (autoOn || devOn) {
            sideTap?.offer48kPcm(rawPcm)
        }
        if (rawWavRecorder.isRecording.value) {
            rawWavRecorder.offerPcm(rawPcm)
            if (!rawWavRecorder.isRecording.value) {
                isRecordingRawSample.value = false
                lastRawSampleName.value = rawWavRecorder.lastSavedFile.value
            }
        }

        val isLocalSafeDfCap = transcriber is com.example.fahrplan.transcribe.NativeSpeechTranscriber ||
            transcriber is com.example.fahrplan.transcribe.SherpaZipformerThaiTranscriber
        val neuralEngine = if (autoOn && neuralAdaptiveAudioEnabled) getOrCreateNeuralEngine() else null
        val neuralDecision = if (neuralEngine != null && neuralEngine.isReady && !neuralEngine.hasFailed) {
            neuralEngine.evaluateFrame(
                rawPcm48k = rawPcm,
                maxDeepFilterStrength = if (isLocalSafeDfCap) 0.42f else 1.0f,
                yamnet = latestYamnet
            )
        } else null
        val useNeural = neuralDecision != null && !neuralDecision.isFallback

        val profile: DspTargetProfile = when {
            useNeural -> neuralDecision!!.profile
            autoOn -> autoEnvEngine.currentProfile
            else -> DspTargetProfile(
                mode = AudioEnvironmentMode.QUIET_CLEAR,
                highPassEnabled = highPassEnabled,
                deepFilterEnabled = deepFilterEnabled,
                deepFilterStrength = deepFilterStrength,
                rnNoiseEnabled = rnNoiseEnabled
            )
        }

        val hpfProcessed = if (profile.highPassEnabled) localHighPassFilter.process(rawPcm) else rawPcm
        val dryProcessed = if (useNeural && neuralDecision!!.dereverbStrength > 0.01f) {
            dereverbFilter.process(hpfProcessed, strength = neuralDecision.dereverbStrength)
        } else hpfProcessed
        val eqProcessed = if (useNeural && neuralDecision!!.vocalEqMix > 0.01f) {
            vocalEqFilter.process(dryProcessed, neuralDecision.vocalEqMix)
        } else dryProcessed
        val dfProcessed = if (profile.deepFilterEnabled) {
            runCatching { localDeepFilterHelper.process(eqProcessed, profile.deepFilterStrength) }.getOrElse { eqProcessed }
        } else eqProcessed
        val noiseFreePcm = if (profile.rnNoiseEnabled && !allowBypassRnNoise) {
            runCatching { localRnNoiseHelper.process(dfProcessed) }.getOrElse { dfProcessed }
        } else dfProcessed

        val nowMs = System.currentTimeMillis()
        val speechProbNow = if (useNeural) neuralDecision!!.sileroSpeechProb else latestYamnet.speechProb
        if (speechProbNow >= 0.45f || latestYamnet.speechProb >= 0.40f) {
            lastSpeechDetectedMs = nowMs
        }
        val dtSec = ((nowMs - lastFrameTimeMs).coerceIn(10L, 250L)) / 1000f
        lastFrameTimeMs = nowMs

        val rawRmsDb = if (autoOn || devOn) SpeechGatedGainController.computeRmsDb(rawPcm) else -60f
        val postFilterRmsDb = if (autoOn || devOn) SpeechGatedGainController.computeRmsDb(noiseFreePcm) else -60f

        val processedPcm: ByteArray
        val activeGain: Float
        if (autoOn) {
            activeGain = speechGatedAgc.updateGain(
                rawRmsDb = rawRmsDb,
                postFilterRmsDb = postFilterRmsDb,
                noiseFloorDb = latestNoiseFloorDb,
                speechProb = if (useNeural) neuralDecision!!.sileroSpeechProb else latestYamnet.speechProb,
                dtSeconds = dtSec,
                targetSpeechDbOverride = if (useNeural) neuralDecision!!.targetSpeechDb else -16f,
                requireSpeechProbGate = false,
                maxRiseDbPerSecOverride = 15.0f
            )
            processedPcm = speechGatedAgc.applyGainAndSoftLimit(noiseFreePcm, activeGain)
            if (useNeural) {
                neuralEngine?.recordPostFilterFeedback(postFilterRmsDb, speechGatedAgc.lastLimiterActive)
            }
        } else {
            activeGain = if (adaptiveMicGainEnabled) {
                adaptiveGainController.update(rawPcm, noiseFreePcm, true)
            } else {
                audioGain
            }
            processedPcm = AudioUtils.applyGain(noiseFreePcm, activeGain)
        }

        if (devOn && nowMs - lastTelemetryEmitMs >= 200L) {
            lastTelemetryEmitMs = nowMs
            val outRmsDb = SpeechGatedGainController.computeRmsDb(processedPcm)
            audioTelemetry.value = AudioTelemetrySnapshot(
                isAutoEnabled = autoOn,
                micSource = source,
                mode = profile.mode,
                rawRmsDb = rawRmsDb,
                outRmsDb = outRmsDb,
                noiseFloorDb = latestNoiseFloorDb,
                yamnet = latestYamnet,
                activeDsp = profile,
                activeGain = activeGain,
                limiterActive = autoOn && speechGatedAgc.lastLimiterActive,
                overFilterBackoff = autoOn && speechGatedAgc.lastOverFilterBackoff
            )
        }

        return processedPcm
    }

    private fun dispatchProcessedAudio(processedPcm: ByteArray) {
        val engine = neuralEnvEngine
        val isNativeSoda = transcriber is com.example.fahrplan.transcribe.NativeSpeechTranscriber ||
            transcriber is com.example.fahrplan.transcribe.SherpaZipformerThaiTranscriber
        val useSileroGate = !isNativeSoda && autoAdaptiveAudioEnabled && neuralAdaptiveAudioEnabled &&
            engine != null && engine.isReady && !engine.hasFailed
        // Never hard-zero Google SODA's EXTRA_AUDIO_SOURCE pipe (triggers premature onEndOfSpeech resets).
        // Reserve hard frame-skipping exclusively for Cloud Whisper / Realtime API cost savings.
        if (useSileroGate) {
            val chunks = engine!!.speechGate.process(
                pcmFrame = processedPcm,
                speechProb = engine.lastDecision.sileroSpeechProb,
                emitSilenceWhenClosed = false
            )
            for (chunk in chunks) {
                transcriber?.sendAudio(chunk)
            }
        } else {
            transcriber?.sendAudio(processedPcm)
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

    fun toggleRawSampleRecording() {
        if (rawWavRecorder.isRecording.value) {
            rawWavRecorder.stop()
            isRecordingRawSample.value = false
            lastRawSampleName.value = rawWavRecorder.lastSavedFile.value
        } else if (isListening.value) {
            val started = rawWavRecorder.start(activeSource)
            isRecordingRawSample.value = started
        }
    }

    fun stopListening() {
        // Temporarily instrumented to identify what stops a phone-mic session (see STOP_CALLER tag).
        Log.i(TAG, "STOP_CALLER stopListening() invoked", Throwable("stopListening caller"))
        if (rawWavRecorder.isRecording.value) {
            rawWavRecorder.stop()
            isRecordingRawSample.value = false
            lastRawSampleName.value = rawWavRecorder.lastSavedFile.value
        }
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
        neuralEnvEngine?.release()
        neuralEnvEngine = null

        serviceScope.cancel()
    }
}
package com.example.fahrplan.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt

/**
 * Lightweight on-device neural Speaker Change Detector using 3D-Speaker CAM++ INT8 ONNX
 * (assets/speaker_campplus_int8.onnx) fed asynchronously from RawAudioSideTap.
 *
 * Completely decoupled from the audio capture & ASR hot path: never blocks audio delivery.
 */
class SpeakerChangeDetector(
    private val context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        private const val TAG = "SpeakerChangeDetector"
        private const val MODEL_ASSET_NAME = "speaker_campplus_int8.onnx"
        private const val WINDOW_SAMPLES_16K = 19_200 // 1.2 seconds @ 16kHz
        private const val POLL_INTERVAL_MS = 650L
        private const val MIN_SPEECH_RMS_PHONE_BT = 0.006f   // ~-44 dBFS (handles quiet conversational phone/BT mics)
        private const val MIN_SPEECH_RMS_GLASSES = 0.0022f   // ~-53 dBFS (handles Even G1 LC3 temple mic)
        private const val TARGET_NORM_RMS = 0.125f           // -18 dBFS normalized loudness for CAM++ Fbank
        private const val MIN_VOICED_FRAME_RATIO = 0.30f
    }

    @Volatile var enabled: Boolean = false

    private val tracker = SpeakerChangeTracker()
    private val pendingChangeFlag = AtomicBoolean(false)
    private val pendingSpeakerTag = AtomicReference<String?>(null)
    private var pollJob: Job? = null

    @Volatile private var ortEnv: OrtEnvironment? = null
    @Volatile private var ortSession: OrtSession? = null
    @Volatile private var inputName: String = "x"
    @Volatile private var loadFailed = false

    fun start(
        rawSideTap: RawAudioSideTap,
        source: com.example.fahrplan.controller.MicLoopbackController.AudioSource =
            com.example.fahrplan.controller.MicLoopbackController.AudioSource.PHONE,
        isSpeechActiveProvider: () -> Boolean = { true }
    ) {
        stop(resetTracker = false)
        if (!enabled) return

        val isGlasses = source == com.example.fahrplan.controller.MicLoopbackController.AudioSource.GLASSES
        val minSpeechRms = if (isGlasses) MIN_SPEECH_RMS_GLASSES else MIN_SPEECH_RMS_PHONE_BT
        val maxPreGain = if (isGlasses) 50.0f else 24.0f

        pollJob = scope.launch(Dispatchers.Default) {
            if (!ensureSessionLoaded()) return@launch
            while (isActive && enabled) {
                delay(POLL_INTERVAL_MS)
                try {
                    if (!isSpeechActiveProvider()) continue
                    val pcm = rawSideTap.snapshotLatest(WINDOW_SAMPLES_16K) ?: continue
                    val rms = computeRms(pcm)
                    if (rms < minSpeechRms) continue

                    // Normalize quiet raw mic audio (e.g. G1 -50 dBFS or distant phone -40 dBFS)
                    // into CAM++'s expected -18 dBFS dynamic range before voiced-frame check & Fbank.
                    val gain = (TARGET_NORM_RMS / rms).coerceIn(1.0f, maxPreGain)
                    val normalized = if (gain > 1.05f) {
                        FloatArray(pcm.size) { idx -> (pcm[idx] * gain).coerceIn(-0.98f, 0.98f) }
                    } else {
                        pcm
                    }
                    if (voicedFrameRatio(normalized) < MIN_VOICED_FRAME_RATIO) continue

                    val (numFrames, fbank) = LogMelFbankExtractor.extract(normalized) ?: continue
                    val embedding = runInference(numFrames, fbank) ?: continue
                    val pitchHz = SpeakerChangeTracker.estimateMedianPitchHz(normalized)
                    val decision = tracker.evaluate(embedding, pitchHz = pitchHz)
                    if (decision.speakerChanged) {
                        pendingChangeFlag.set(true)
                        pendingSpeakerTag.set(decision.speakerLabel)
                        Log.i(
                            TAG,
                            "SPEAKER CHANGED -> ${decision.speakerLabel} (slot=${decision.activeSpeakerSlot}, sim=%.3f, f0=%.0fHz)"
                                .format(decision.similarityToActive, pitchHz)
                        )
                    } else {
                        Log.d(
                            TAG,
                            "Same speaker ${decision.speakerLabel} (sim=%.3f, f0=%.0fHz)"
                                .format(decision.similarityToActive, pitchHz)
                        )
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Speaker check skipped: ${e.message}")
                }
            }
        }
    }

    fun stop(resetTracker: Boolean = false) {
        pollJob?.cancel()
        pollJob = null
        pendingChangeFlag.set(false)
        pendingSpeakerTag.set(null)
        if (resetTracker) tracker.reset()
    }

    /** Clears all remembered speaker profiles (call only when the user clears the conversation). */
    fun resetSessionSpeakers() {
        pendingChangeFlag.set(false)
        pendingSpeakerTag.set(null)
        tracker.reset()
    }

    /** Atomically reads and clears the pending speaker-change flag when a transcript chunk commits. */
    fun consumePendingSpeakerChange(): Boolean = pendingChangeFlag.getAndSet(false)

    /** Atomically reads and clears the new speaker tag (e.g. "W1", "M2", "S1") when a switch occurs. */
    fun consumePendingSpeakerTag(): String? {
        pendingChangeFlag.set(false)
        return pendingSpeakerTag.getAndSet(null)
    }

    fun release() {
        stop()
        runCatching { ortSession?.close() }
        ortSession = null
    }

    private fun ensureSessionLoaded(): Boolean {
        if (ortSession != null) return true
        if (loadFailed) return false
        return try {
            val bytes = context.assets.open(MODEL_ASSET_NAME).use { it.readBytes() }
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                setIntraOpNumThreads(2)
            }
            val session = env.createSession(bytes, opts)
            ortEnv = env
            ortSession = session
            inputName = session.inputNames.firstOrNull() ?: "x"
            Log.i(TAG, "Loaded $MODEL_ASSET_NAME (input=$inputName)")
            true
        } catch (e: Exception) {
            loadFailed = true
            Log.e(TAG, "Failed to load $MODEL_ASSET_NAME", e)
            false
        }
    }

    private fun runInference(numFrames: Int, fbank: FloatArray): FloatArray? {
        val env = ortEnv ?: return null
        val session = ortSession ?: return null
        val shape = longArrayOf(1L, numFrames.toLong(), LogMelFbankExtractor.NUM_MELS.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(fbank), shape).use { tensor ->
            session.run(mapOf(inputName to tensor)).use { result ->
                val raw = result[0].value
                return when (raw) {
                    is Array<*> -> (raw.firstOrNull() as? FloatArray)
                    is FloatArray -> raw
                    else -> null
                }
            }
        }
    }

    private fun computeRms(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sumSq = 0.0
        for (s in samples) sumSq += s.toDouble() * s.toDouble()
        return sqrt(sumSq / samples.size).toFloat()
    }

    /** Fraction of 20ms sub-frames with real speech energy (rejects silence + single cough/breath). */
    private fun voicedFrameRatio(samples: FloatArray, frameLen: Int = 320): Float {
        val total = samples.size / frameLen
        if (total <= 0) return 0f
        var voiced = 0
        for (f in 0 until total) {
            var sumSq = 0.0
            val off = f * frameLen
            for (j in 0 until frameLen) {
                val s = samples[off + j].toDouble()
                sumSq += s * s
            }
            if (sqrt(sumSq / frameLen) >= 0.018) voiced++
        }
        return voiced.toFloat() / total.toFloat()
    }
}

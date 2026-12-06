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
        private const val MIN_SPEECH_RMS = 0.025f
        private const val MIN_VOICED_FRAME_RATIO = 0.35f
    }

    @Volatile var enabled: Boolean = false

    private val tracker = SpeakerChangeTracker()
    private val pendingChangeFlag = AtomicBoolean(false)
    private var pollJob: Job? = null

    @Volatile private var ortEnv: OrtEnvironment? = null
    @Volatile private var ortSession: OrtSession? = null
    @Volatile private var inputName: String = "x"
    @Volatile private var loadFailed = false

    fun start(rawSideTap: RawAudioSideTap) {
        stop()
        tracker.reset()
        pendingChangeFlag.set(false)
        if (!enabled) return

        pollJob = scope.launch(Dispatchers.Default) {
            if (!ensureSessionLoaded()) return@launch
            while (isActive && enabled) {
                delay(POLL_INTERVAL_MS)
                try {
                    val pcm = rawSideTap.snapshotLatest(WINDOW_SAMPLES_16K) ?: continue
                    val rms = computeRms(pcm)
                    if (rms < MIN_SPEECH_RMS || voicedFrameRatio(pcm) < MIN_VOICED_FRAME_RATIO) continue

                    val (numFrames, fbank) = LogMelFbankExtractor.extract(pcm) ?: continue
                    val embedding = runInference(numFrames, fbank) ?: continue
                    val decision = tracker.evaluate(embedding)
                    if (decision.speakerChanged) {
                        pendingChangeFlag.set(true)
                        Log.i(
                            TAG,
                            "SPEAKER CHANGED -> slot=${decision.activeSpeakerSlot} (sim=%.3f, rms=%.3f)"
                                .format(decision.similarityToActive, rms)
                        )
                    } else {
                        Log.d(
                            TAG,
                            "Same speaker slot=${decision.activeSpeakerSlot} (sim=%.3f)"
                                .format(decision.similarityToActive)
                        )
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Speaker check skipped: ${e.message}")
                }
            }
        }
    }

    fun stop() {
        pollJob?.cancel()
        pollJob = null
        pendingChangeFlag.set(false)
        tracker.reset()
    }

    /** Atomically reads and clears the pending speaker-change flag when a transcript chunk commits. */
    fun consumePendingSpeakerChange(): Boolean = pendingChangeFlag.getAndSet(false)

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

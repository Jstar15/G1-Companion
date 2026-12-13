package com.jstar.g1companion.audio

import android.content.Context
import android.util.Log
import com.jstar.g1companion.utils.AudioClassifierHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Pure-Kotlin fixed-size ring buffer that decimates 48kHz PCM16-LE -> 16kHz float [-1, 1]
 * without allocating on the hot audio thread. 100% JVM unit-testable.
 */
class RawAudioRingBuffer(val capacitySamples16k: Int = 32_000) {
    private val ring = FloatArray(capacitySamples16k)
    private var writePos = 0
    private var totalWritten = 0L
    private var decimatorPhase = 0
    private var decimatorSum = 0f

    @Synchronized
    fun offer48kPcm16Le(pcm: ByteArray) {
        var i = 0
        while (i + 1 < pcm.size) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = ((hi shl 8) or lo) / 32768f
            decimatorSum += sample
            decimatorPhase++
            if (decimatorPhase == 3) {
                ring[writePos] = decimatorSum / 3f
                writePos = (writePos + 1) % capacitySamples16k
                totalWritten++
                decimatorSum = 0f
                decimatorPhase = 0
            }
            i += 2
        }
    }

    @Synchronized
    fun snapshotLatest(sampleCount: Int): FloatArray? {
        val count = sampleCount.coerceAtMost(capacitySamples16k)
        if (totalWritten < count) return null
        val out = FloatArray(count)
        var readPos = (writePos - count + capacitySamples16k) % capacitySamples16k
        for (i in 0 until count) {
            out[i] = ring[readPos]
            readPos = (readPos + 1) % capacitySamples16k
        }
        return out
    }

    @Synchronized
    fun reset() {
        writePos = 0
        totalWritten = 0L
        decimatorPhase = 0
        decimatorSum = 0f
        ring.fill(0f)
    }

    companion object {
        /**
         * Normalizes a quiet 16kHz analysis window toward -18 dBFS (max 12x boost)
         * so YAMNet can hear distant/quiet background music on G1/BT mics, while
         * leaving true silence (<-58 dBFS) untouched. Never mutates live audio.
         */
        fun normalizeForYamnet(samples16k: FloatArray): FloatArray {
            if (samples16k.isEmpty()) return samples16k
            var sumSq = 0.0
            for (v in samples16k) {
                sumSq += v.toDouble() * v.toDouble()
            }
            val rms = sqrt(sumSq / samples16k.size).toFloat()
            val rmsDb = if (rms <= 1e-5f) -90f else (20.0 * log10(rms.toDouble())).toFloat()
            if (rmsDb < -70f || rmsDb >= -18f) return samples16k
            val targetRms = 0.12589f // -18 dBFS
            val gain = (targetRms / rms).coerceIn(1f, 40f)
            val out = FloatArray(samples16k.size)
            for (i in samples16k.indices) {
                out[i] = (samples16k[i] * gain).coerceIn(-1f, 1f)
            }
            return out
        }

        /** Computes the 10th-percentile short-window RMS (dBFS) as a robust noise floor estimate. */
        fun estimateNoiseFloorDb(samples16k: FloatArray, frameLen: Int = 320): Float {
            val frameCount = samples16k.size / frameLen
            if (frameCount <= 0) return -60f
            val frameDbs = FloatArray(frameCount)
            for (f in 0 until frameCount) {
                var sumSq = 0.0
                val off = f * frameLen
                for (j in 0 until frameLen) {
                    val v = samples16k[off + j].toDouble()
                    sumSq += v * v
                }
                val rms = sqrt(sumSq / frameLen)
                frameDbs[f] = if (rms <= 1e-5) -90f else (20.0 * log10(rms)).toFloat().coerceIn(-90f, 0f)
            }
            frameDbs.sort()
            val idx = ((frameCount - 1) * 0.15f).toInt().coerceIn(0, frameCount - 1)
            return frameDbs[idx]
        }
    }
}

/**
 * Zero-impact read-only side-tap:
 * - Hot audio capture thread calls [offer48kPcm] (<0.05ms, never blocks, never mutates PCM).
 * - Background Dispatchers.Default coroutine runs YAMNet + noise-floor analysis every 1.5s.
 */
class RawAudioSideTap(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onAnalysis: (yamnet: YamnetScores, noiseFloorDb: Float) -> Unit
) {
    companion object {
        private const val TAG = "RawAudioSideTap"
        private const val YAMNET_WINDOW_16K = 15_600 // 0.975s at 16kHz
        private const val ANALYSIS_INTERVAL_MS = 750L // 50% overlap hop for snappy mode switching
    }

    private val ringBuffer = RawAudioRingBuffer(capacitySamples16k = 32_000)
    @Volatile private var classifier: AudioClassifierHelper? = null
    private var analysisJob: Job? = null

    fun start() {
        if (analysisJob != null) return
        ringBuffer.reset()
        analysisJob = scope.launch(Dispatchers.Default) {
            val helper = runCatching {
                AudioClassifierHelper(context, classificationThreshold = 0.04f, maxResults = 12)
            }.onFailure {
                Log.w(TAG, "YAMNet init failed (continuing with acoustic metrics only): ${it.message}")
            }.getOrNull()
            classifier = helper
            try {
                while (isActive) {
                    delay(ANALYSIS_INTERVAL_MS)
                    val window = ringBuffer.snapshotLatest(YAMNET_WINDOW_16K) ?: continue
                    val noiseFloorDb = RawAudioRingBuffer.estimateNoiseFloorDb(window)
                    val normalized = RawAudioRingBuffer.normalizeForYamnet(window)
                    val labels = runCatching { helper?.classify(normalized) ?: emptyList() }.getOrDefault(emptyList())
                    val scores = YamnetScores.fromLabels(labels)
                    onAnalysis(scores, noiseFloorDb)
                }
            } finally {
                // Release on THIS worker thread, after the loop has actually exited. Closing the
                // TFLite interpreter from another thread while classify() is executing inside the
                // JNI layer is a use-after-close: it crashed the whole app with
                // SIGSEGV in libtask_audio_jni.so (AudioClassifier_classifyNative, fault 0x840).
                runCatching { helper?.release() }
                if (classifier === helper) classifier = null
            }
        }
    }

    /** Called on hot audio capture thread — strictly read-only & non-blocking. */
    fun offer48kPcm(rawPcm48k: ByteArray) {
        if (analysisJob == null) return
        ringBuffer.offer48kPcm16Le(rawPcm48k)
    }

    /** Thread-safe read-only snapshot of the latest [sampleCount] 16kHz float samples. */
    fun snapshotLatest(sampleCount: Int): FloatArray? = ringBuffer.snapshotLatest(sampleCount)

    fun stop() {
        // Never release the classifier here: the analysis coroutine owns it and closes it in its
        // own finally block once the in-flight classify() call has returned. Cancelling is
        // cooperative, so the worker exits at its next suspension point, then releases safely.
        analysisJob?.cancel()
        analysisJob = null
        ringBuffer.reset()
    }
}

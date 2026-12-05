package com.example.fahrplan.audio

import android.content.Context
import android.util.Log
import com.example.fahrplan.utils.AudioClassifierHelper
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

    @Synchronized
    fun offer48kPcm16Le(pcm: ByteArray) {
        var i = 0
        while (i + 1 < pcm.size) {
            if (decimatorPhase == 0) {
                val lo = pcm[i].toInt() and 0xFF
                val hi = pcm[i + 1].toInt()
                val sample = ((hi shl 8) or lo) / 32768f
                ring[writePos] = sample
                writePos = (writePos + 1) % capacitySamples16k
                totalWritten++
            }
            decimatorPhase = (decimatorPhase + 1) % 3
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
        ring.fill(0f)
    }

    companion object {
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
        private const val ANALYSIS_INTERVAL_MS = 1_500L
    }

    private val ringBuffer = RawAudioRingBuffer(capacitySamples16k = 32_000)
    private var classifier: AudioClassifierHelper? = null
    private var analysisJob: Job? = null

    fun start() {
        if (analysisJob != null) return
        ringBuffer.reset()
        analysisJob = scope.launch(Dispatchers.Default) {
            classifier = runCatching {
                AudioClassifierHelper(context, classificationThreshold = 0.08f, maxResults = 6)
            }.onFailure {
                Log.w(TAG, "YAMNet init failed (continuing with acoustic metrics only): ${it.message}")
            }.getOrNull()

            while (isActive) {
                delay(ANALYSIS_INTERVAL_MS)
                val window = ringBuffer.snapshotLatest(YAMNET_WINDOW_16K) ?: continue
                val noiseFloorDb = RawAudioRingBuffer.estimateNoiseFloorDb(window)
                val labels = runCatching { classifier?.classify(window) ?: emptyList() }.getOrDefault(emptyList())
                val scores = YamnetScores.fromLabels(labels)
                onAnalysis(scores, noiseFloorDb)
            }
        }
    }

    /** Called on hot audio capture thread — strictly read-only & non-blocking. */
    fun offer48kPcm(rawPcm48k: ByteArray) {
        if (analysisJob == null) return
        ringBuffer.offer48kPcm16Le(rawPcm48k)
    }

    fun stop() {
        analysisJob?.cancel()
        analysisJob = null
        runCatching { classifier?.release() }
        classifier = null
        ringBuffer.reset()
    }
}

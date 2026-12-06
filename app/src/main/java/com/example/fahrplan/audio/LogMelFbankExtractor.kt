package com.example.fahrplan.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

/**
 * Pure-Kotlin 80-bin Log-Mel Filterbank extractor (16kHz, 25ms frame, 10ms hop, 512-pt FFT, CMVN)
 * matching 3D-Speaker CAM++ / Kaldi fbank preprocessing. 100% JVM unit-testable.
 */
object LogMelFbankExtractor {
    const val SAMPLE_RATE = 16_000
    const val FRAME_LENGTH = 400 // 25ms
    const val FRAME_SHIFT = 160  // 10ms
    const val FFT_SIZE = 512
    const val NUM_BINS = FFT_SIZE / 2 + 1 // 257
    const val NUM_MELS = 80
    private const val PRE_EMPHASIS = 0.97f
    private const val LOW_FREQ_HZ = 20.0
    private const val HIGH_FREQ_HZ = 7600.0

    // Precomputed Povey window (Hamming-like, used by Kaldi/3D-Speaker)
    private val window = FloatArray(FRAME_LENGTH) { n ->
        val w = 0.5 - 0.5 * cos(2.0 * PI * n / (FRAME_LENGTH - 1))
        w.pow(0.85).toFloat()
    }

    // Precomputed Mel triangular filterbank [NUM_MELS][NUM_BINS]
    private val melFilters: Array<FloatArray> by lazy { buildMelFilterbank() }

    /**
     * Extracts [numFrames x 80] CMVN-normalized Log-Mel features from 16kHz float PCM (-1f..1f).
     * Returns null if audio is too short (< 1 frame).
     */
    fun extract(pcm16k: FloatArray): Pair<Int, FloatArray>? {
        if (pcm16k.size < FRAME_LENGTH) return null
        val numFrames = 1 + (pcm16k.size - FRAME_LENGTH) / FRAME_SHIFT
        if (numFrames <= 0) return null

        val features = FloatArray(numFrames * NUM_MELS)
        val real = FloatArray(FFT_SIZE)
        val imag = FloatArray(FFT_SIZE)
        val power = FloatArray(NUM_BINS)
        val filters = melFilters

        for (frame in 0 until numFrames) {
            val offset = frame * FRAME_SHIFT
            real.fill(0f)
            imag.fill(0f)

            // Pre-emphasis + windowing
            var prev = pcm16k[offset]
            real[0] = prev * window[0]
            for (i in 1 until FRAME_LENGTH) {
                val cur = pcm16k[offset + i]
                real[i] = (cur - PRE_EMPHASIS * prev) * window[i]
                prev = cur
            }

            fftRadix2(real, imag)

            for (k in 0 until NUM_BINS) {
                power[k] = real[k] * real[k] + imag[k] * imag[k]
            }

            val rowOffset = frame * NUM_MELS
            for (m in 0 until NUM_MELS) {
                val f = filters[m]
                var energy = 0f
                for (k in 0 until NUM_BINS) {
                    val w = f[k]
                    if (w != 0f) energy += w * power[k]
                }
                features[rowOffset + m] = ln(energy.coerceAtLeast(1e-6f))
            }
        }

        // Per-utterance Cepstral Mean Normalization (CMVN) — required by 3D-Speaker CAM++
        for (m in 0 until NUM_MELS) {
            var sum = 0f
            for (frame in 0 until numFrames) {
                sum += features[frame * NUM_MELS + m]
            }
            val mean = sum / numFrames
            for (frame in 0 until numFrames) {
                features[frame * NUM_MELS + m] -= mean
            }
        }

        return numFrames to features
    }

    private fun hzToMel(hz: Double): Double = 1127.0 * ln(1.0 + hz / 700.0)
    private fun melToHz(mel: Double): Double = 700.0 * (kotlin.math.exp(mel / 1127.0) - 1.0)

    private fun buildMelFilterbank(): Array<FloatArray> {
        val lowMel = hzToMel(LOW_FREQ_HZ)
        val highMel = hzToMel(HIGH_FREQ_HZ)
        val melPoints = DoubleArray(NUM_MELS + 2) { i ->
            lowMel + (highMel - lowMel) * i / (NUM_MELS + 1)
        }
        val binFreqStep = SAMPLE_RATE.toDouble() / FFT_SIZE
        val filters = Array(NUM_MELS) { FloatArray(NUM_BINS) }

        for (m in 0 until NUM_MELS) {
            val leftHz = melToHz(melPoints[m])
            val centerHz = melToHz(melPoints[m + 1])
            val rightHz = melToHz(melPoints[m + 2])
            for (k in 0 until NUM_BINS) {
                val freq = k * binFreqStep
                val weight = when {
                    freq in leftHz..centerHz && centerHz > leftHz -> (freq - leftHz) / (centerHz - leftHz)
                    freq in centerHz..rightHz && rightHz > centerHz -> (rightHz - freq) / (rightHz - centerHz)
                    else -> 0.0
                }
                filters[m][k] = weight.toFloat()
            }
        }
        return filters
    }

    /** In-place iterative radix-2 Cooley-Tukey FFT (length must be power of 2). */
    private fun fftRadix2(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }

        var len = 2
        while (len <= n) {
            val half = len shr 1
            val angle = -2.0 * PI / len
            val wStepR = cos(angle).toFloat()
            val wStepI = sin(angle).toFloat()
            var i = 0
            while (i < n) {
                var wR = 1f
                var wI = 0f
                for (k in 0 until half) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val idx = i + k + half
                    val vR = real[idx] * wR - imag[idx] * wI
                    val vI = real[idx] * wI + imag[idx] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[idx] = uR - vR
                    imag[idx] = uI - vI
                    val nextWR = wR * wStepR - wI * wStepI
                    wI = wR * wStepI + wI * wStepR
                    wR = nextWR
                }
                i += len
            }
            len = len shl 1
        }
    }
}

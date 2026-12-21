package com.jstar.g1companion.transcribe

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Whisper's log-mel front end (n_fft=400, hop=160, 80 Slaney mel bins, 30 s window), pure Kotlin so
 * it matches the reference implementation without any native dependency.
 *
 * Only frames that touch real audio are transformed; the zero-padded tail of the 30 s window has a
 * known constant value (log10(1e-10)), which keeps a 6-8 s clip to roughly 600-800 DFT frames.
 */
internal object WhisperLogMel {
    const val SAMPLE_RATE = 16_000
    const val N_FFT = 400
    const val HOP = 160
    const val N_MELS = 80
    const val N_FRAMES = 3000
    private const val N_BINS = N_FFT / 2 + 1

    private val window = FloatArray(N_FFT) { (0.5 - 0.5 * cos(2.0 * PI * it / N_FFT)).toFloat() }
    private val cosTable = Array(N_BINS) { k -> FloatArray(N_FFT) { n -> cos(2.0 * PI * k * n / N_FFT).toFloat() } }
    private val sinTable = Array(N_BINS) { k -> FloatArray(N_FFT) { n -> sin(2.0 * PI * k * n / N_FFT).toFloat() } }

    /** Slaney-scale mel filterbank [N_MELS][N_BINS], area-normalised (librosa defaults, fmax = 8 kHz). */
    internal val filters: Array<FloatArray> by lazy { buildFilters() }

    private fun hzToMel(hz: Double): Double {
        val fSp = 200.0 / 3
        val minLogHz = 1000.0
        val minLogMel = minLogHz / fSp
        val logStep = ln(6.4) / 27.0
        return if (hz >= minLogHz) minLogMel + ln(hz / minLogHz) / logStep else hz / fSp
    }

    private fun melToHz(mel: Double): Double {
        val fSp = 200.0 / 3
        val minLogHz = 1000.0
        val minLogMel = minLogHz / fSp
        val logStep = ln(6.4) / 27.0
        return if (mel >= minLogMel) minLogHz * Math.exp(logStep * (mel - minLogMel)) else fSp * mel
    }

    private fun buildFilters(): Array<FloatArray> {
        val melMin = hzToMel(0.0)
        val melMax = hzToMel(8000.0)
        val points = DoubleArray(N_MELS + 2) { melToHz(melMin + (melMax - melMin) * it / (N_MELS + 1)) }
        val fftFreqs = DoubleArray(N_BINS) { it * SAMPLE_RATE.toDouble() / N_FFT }
        return Array(N_MELS) { i ->
            val lo = points[i]
            val mid = points[i + 1]
            val hi = points[i + 2]
            val enorm = 2.0 / (hi - lo)
            FloatArray(N_BINS) { k ->
                val f = fftFreqs[k]
                val lower = (f - lo) / (mid - lo)
                val upper = (hi - f) / (hi - mid)
                (max(0.0, min(lower, upper)) * enorm).toFloat()
            }
        }
    }

    /** Returns the normalised log-mel as a row-major [N_MELS][N_FRAMES] array (flattened). */
    fun compute(samples: FloatArray): FloatArray {
        val n = samples.size
        // Frame t is centred on sample t*HOP (reflect padded). Frames whose window lies wholly past
        // the audio are all-zero, i.e. a constant.
        val realFrames = min(N_FRAMES, (n + N_FFT / 2) / HOP + 1)
        val logSpec = FloatArray(N_MELS * N_FRAMES) { -10f }
        val frame = FloatArray(N_FFT)
        val power = FloatArray(N_BINS)
        for (t in 0 until realFrames) {
            val start = t * HOP - N_FFT / 2
            for (i in 0 until N_FFT) {
                var idx = start + i
                if (idx < 0) idx = -idx // reflect at the left edge
                frame[i] = (if (idx < n) samples[idx] else 0f) * window[i]
            }
            for (k in 0 until N_BINS) {
                val c = cosTable[k]
                val s = sinTable[k]
                var re = 0f
                var im = 0f
                for (i in 0 until N_FFT) {
                    val x = frame[i]
                    re += x * c[i]
                    im -= x * s[i]
                }
                power[k] = re * re + im * im
            }
            for (m in 0 until N_MELS) {
                val f = filters[m]
                var acc = 0f
                for (k in 0 until N_BINS) acc += f[k] * power[k]
                logSpec[m * N_FRAMES + t] = log10(max(acc, 1e-10f))
            }
        }
        var maxVal = -Float.MAX_VALUE
        for (v in logSpec) if (v > maxVal) maxVal = v
        val floor = maxVal - 8f
        for (i in logSpec.indices) logSpec[i] = (max(logSpec[i], floor) + 4f) / 4f
        return logSpec
    }
}

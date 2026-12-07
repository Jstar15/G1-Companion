package com.example.fahrplan.audio

import com.example.fahrplan.controller.MicLoopbackController
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Computes the exact 17 causal audio features (zero future lookahead) matching
 * `audio-lab/dsp_core.py::CausalFeatureExtractor` for `adaptive_audio_policy.onnx`.
 */
class CausalAudioFeatureExtractor(
    private var micSource: MicLoopbackController.AudioSource = MicLoopbackController.AudioSource.PHONE
) {
    companion object {
        const val FEATURE_DIM = 20
        const val SR_16K = 16_000
        private const val FFT_SIZE = 2048 // Next power-of-two >= 1600 (100ms @ 16kHz)
        private const val HISTORY_SIZE = 30 // 3.0s causal rolling window at 100ms hop

        fun computeRmsDb(samples: FloatArray): Float {
            if (samples.isEmpty()) return -90f
            var sumSq = 0.0
            for (s in samples) {
                sumSq += (s * s).toDouble()
            }
            val rms = sqrt(sumSq / samples.size + 1e-12)
            return (20.0 * log10(rms)).toFloat().coerceIn(-90f, 0f)
        }

        /** 3:1 averaging decimation from 48kHz 16-bit LE mono PCM to 16kHz float [-1, 1]. */
        fun downsample48kPcm16To16kFloat(pcm48k: ByteArray): FloatArray {
            val totalSamples48k = pcm48k.size / 2
            val outLen = totalSamples48k / 3
            if (outLen <= 0) return FloatArray(0)
            val out = FloatArray(outLen)
            val invScale = 1f / (3f * 32768f)
            var outIdx = 0
            var byteIdx = 0
            while (outIdx < outLen && byteIdx + 5 < pcm48k.size) {
                val s0 = ((pcm48k[byteIdx + 1].toInt() shl 8) or (pcm48k[byteIdx].toInt() and 0xFF)).toShort().toInt()
                val s1 = ((pcm48k[byteIdx + 3].toInt() shl 8) or (pcm48k[byteIdx + 2].toInt() and 0xFF)).toShort().toInt()
                val s2 = ((pcm48k[byteIdx + 5].toInt() shl 8) or (pcm48k[byteIdx + 4].toInt() and 0xFF)).toShort().toInt()
                out[outIdx++] = (s0 + s1 + s2) * invScale
                byteIdx += 6
            }
            return out
        }

        /** Maps [0..1] policy output to [-26..-14 dBFS] SODA-safe target speech level. */
        fun normToTargetDb(norm: Float): Float = (-26f + norm.coerceIn(0f, 1f) * 12f)
    }

    private val rmsHistory = FloatArray(HISTORY_SIZE)
    private var historyCount = 0
    private var historyIdx = 0

    var prevDf: Float = 0.20f
    var prevGainNorm: Float = 0.50f
    var prevGate: Float = 0.0f
    private var emaRmsNorm: Float = 0.35f
    private var emaSilero: Float = 0.0f

    // Reusable FFT scratch buffers (zero per-frame heap churn)
    private val fftRe = FloatArray(FFT_SIZE)
    private val fftIm = FloatArray(FFT_SIZE)
    private val sortedRms = FloatArray(HISTORY_SIZE)

    fun reset(source: MicLoopbackController.AudioSource = micSource) {
        micSource = source
        historyCount = 0
        historyIdx = 0
        prevDf = 0.20f
        prevGainNorm = 0.50f
        prevGate = 0.0f
        emaRmsNorm = 0.35f
        emaSilero = 0.0f
    }

    fun extractFrame(
        rawFrame16k: FloatArray,
        postFilterRmsDb: Float,
        limiterHitRate: Float,
        sileroSpeechProb: Float
    ): FloatArray {
        val rawDb = computeRmsDb(rawFrame16k)
        var peakAbs = 1e-6f
        for (s in rawFrame16k) {
            val a = kotlin.math.abs(s)
            if (a > peakAbs) peakAbs = a
        }
        val peakDb = (20.0 * log10(peakAbs.toDouble())).toFloat().coerceIn(-90f, 0f)
        val crestNorm = ((peakDb - rawDb) / 30f).coerceIn(0f, 1f)

        rmsHistory[historyIdx] = rawDb
        historyIdx = (historyIdx + 1) % HISTORY_SIZE
        if (historyCount < HISTORY_SIZE) historyCount++

        val noiseFloorDb = percentile15()
        val snrDb = rawDb - noiseFloorDb

        // Apply Hann window and zero-pad into FFT_SIZE
        val n = rawFrame16k.size.coerceAtMost(FFT_SIZE)
        fftRe.fill(0f)
        fftIm.fill(0f)
        val denom = (n - 1).coerceAtLeast(1).toDouble()
        for (i in 0 until n) {
            val w = (0.5 - 0.5 * cos(2.0 * PI * i / denom)).toFloat()
            fftRe[i] = rawFrame16k[i] * w
        }
        fftInPlace(fftRe, fftIm)

        val half = FFT_SIZE / 2
        val binHz = SR_16K.toFloat() / FFT_SIZE.toFloat()
        var totalPower = 1e-12
        var lowPower = 0.0
        var speechPower = 0.0
        var highPower = 0.0
        var logPowerSum = 0.0

        for (k in 0..half) {
            val re = fftRe[k].toDouble()
            val im = fftIm[k].toDouble()
            val mag = sqrt(re * re + im * im) + 1e-9
            val p = mag * mag
            totalPower += p
            logPowerSum += ln(p + 1e-12)
            val freq = k * binHz
            when {
                freq < 300f -> lowPower += p
                freq <= 3400f -> speechPower += p
                else -> highPower += p
            }
        }

        val lowRatio = (lowPower / totalPower).toFloat()
        val speechRatio = (speechPower / totalPower).toFloat()
        val highRatio = (highPower / totalPower).toFloat()
        val binCount = (half + 1).toDouble()
        val geo = exp(logPowerSum / binCount)
        val arith = (totalPower / binCount) + 1e-12
        val flatness = (geo / arith).toFloat().coerceIn(0f, 1f)

        var zc = 0
        if (rawFrame16k.size > 1) {
            for (i in 0 until rawFrame16k.size - 1) {
                if (rawFrame16k[i] * rawFrame16k[i + 1] < 0f) zc++
            }
        }
        val zcr = if (rawFrame16k.size > 1) zc.toFloat() / (rawFrame16k.size - 1).toFloat() else 0f

        val postDropDb = (rawDb - postFilterRmsDb).coerceIn(-10f, 40f)
        val micPhone = if (micSource == MicLoopbackController.AudioSource.PHONE) 1f else 0f
        val micBt = if (micSource == MicLoopbackController.AudioSource.BLUETOOTH) 1f else 0f
        val micG1 = if (micSource == MicLoopbackController.AudioSource.GLASSES) 1f else 0f

        val rawNorm = (rawDb + 90f) / 90f
        val spClamped = sileroSpeechProb.coerceIn(0f, 1f)
        emaRmsNorm = 0.18f * rawNorm + 0.82f * emaRmsNorm
        emaSilero = 0.18f * spClamped + 0.82f * emaSilero

        return floatArrayOf(
            rawNorm,
            (noiseFloorDb + 90f) / 90f,
            (snrDb / 40f).coerceIn(-0.5f, 1.5f),
            lowRatio,
            speechRatio,
            highRatio,
            flatness,
            (zcr * 5f).coerceIn(0f, 1f),
            postDropDb / 30f,
            (limiterHitRate * 10f).coerceIn(0f, 1f),
            prevDf,
            prevGainNorm,
            prevGate,
            micPhone,
            micBt,
            micG1,
            spClamped,
            crestNorm,
            emaRmsNorm,
            emaSilero
        )
    }

    private fun percentile15(): Float {
        if (historyCount == 0) return -60f
        for (i in 0 until historyCount) {
            sortedRms[i] = rmsHistory[i]
        }
        sortedRms.sort(0, historyCount)
        val idx = ((historyCount - 1) * 0.15f).toInt().coerceIn(0, historyCount - 1)
        return sortedRms[idx]
    }

    private fun fftInPlace(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wLenRe = cos(ang).toFloat()
            val wLenIm = sin(ang).toFloat()
            val halfLen = len shr 1
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until halfLen) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + halfLen] * wRe - im[i + k + halfLen] * wIm
                    val vIm = re[i + k + halfLen] * wIm + im[i + k + halfLen] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + halfLen] = uRe - vRe
                    im[i + k + halfLen] = uIm - vIm
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }
}

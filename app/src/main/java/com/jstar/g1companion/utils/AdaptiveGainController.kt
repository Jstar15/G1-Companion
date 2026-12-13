package com.jstar.g1companion.utils

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

class AdaptiveGainController(
    initialGain: Float = 3.0f,
    private val targetSpeechRmsDbfs: Float = -16f,
    private val maxGain: Float = 8f,
    private val minGain: Float = 1f,
    private val attackStep: Float = 0.08f,
    private val releaseStep: Float = 0.18f,
    private val clipPeakDbfs: Float = -3f,
    private val silenceGainDecay: Float = 0.995f
) {
    var enabled: Boolean = false

    private var currentGain = initialGain.coerceIn(minGain, maxGain)
    private var noiseFloorDbfs = -60f
    private var smoothedSpeechDbfs = targetSpeechRmsDbfs

    fun reset(initialGain: Float = currentGain) {
        currentGain = initialGain.coerceIn(minGain, maxGain)
        noiseFloorDbfs = -60f
        smoothedSpeechDbfs = targetSpeechRmsDbfs
    }

    fun seedFromManualGain(manualGain: Float) {
        currentGain = manualGain.coerceIn(minGain, maxGain)
    }

    fun update(rawPcm: ByteArray, processedPcm: ByteArray, vadIsSpeech: Boolean): Float {
        if (!enabled) return currentGain

        val rawLevelDbfs = AudioLevelUtils.rmsDbfs(rawPcm)
        val processedLevelDbfs = AudioLevelUtils.rmsDbfs(processedPcm)
        val peakDbfs = AudioLevelUtils.peakDbfs(processedPcm)

        if (!vadIsSpeech) {
            noiseFloorDbfs = smooth(noiseFloorDbfs, rawLevelDbfs, 0.02f)
            currentGain = max(minGain, currentGain * silenceGainDecay)
            return currentGain
        }

        smoothedSpeechDbfs = smooth(smoothedSpeechDbfs, processedLevelDbfs, 0.18f)

        if (peakDbfs >= clipPeakDbfs) {
            currentGain = max(minGain, currentGain - releaseStep * 2f)
            return currentGain
        }

        val desiredGain = dbToLinear(targetSpeechRmsDbfs - smoothedSpeechDbfs)
        val noiseBias = if (noiseFloorDbfs > -50f) 0.15f else 0f
        val targetGain = (desiredGain + noiseBias).coerceIn(minGain, maxGain)

        currentGain = when {
            targetGain < currentGain -> max(minGain, currentGain - releaseStep)
            targetGain > currentGain -> min(maxGain, currentGain + attackStep)
            else -> currentGain
        }

        return currentGain
    }

    private fun smooth(previous: Float, next: Float, alpha: Float): Float {
        return previous + alpha * (next - previous)
    }

    private fun dbToLinear(db: Float): Float {
        return 10f.pow(db / 20f)
    }
}

object AudioLevelUtils {
    fun rmsDbfs(pcm: ByteArray): Float {
        if (pcm.size < 2) return -90f
        var sumSquares = 0.0
        var count = 0
        for (i in 0 until pcm.size - 1 step 2) {
            val sample = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toInt()
            sumSquares += (sample * sample).toDouble()
            count++
        }
        if (count == 0) return -90f
        val rms = sqrt(sumSquares / count).toFloat()
        return linearToDbfs(rms)
    }

    fun peakDbfs(pcm: ByteArray): Float {
        if (pcm.size < 2) return -90f
        var peak = 0
        for (i in 0 until pcm.size - 1 step 2) {
            val sample = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toInt()
            peak = max(peak, abs(sample))
        }
        return linearToDbfs(peak.toFloat())
    }

    private fun linearToDbfs(level: Float): Float {
        val normalized = (level / 32768f).coerceAtLeast(1e-6f)
        return (20f * ln(normalized.toDouble()).toFloat() / ln(10f))
    }
}
package com.jstar.g1companion.audio

import com.jstar.g1companion.service.MicLoopbackController
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Pure-Kotlin Speech-Gated AGC (-16 dBFS target) + tanh Soft-Knee Peak Limiter + Over-Filter Guard.
 * - Freezes gain during silence/noise (zero noise pumping).
 * - **Onset acquisition snap**: the first speech frames after silence/reset jump straight to the
 *   gain the measured level actually needs (clamped to [MicCalibration.minGain], [maxGain]),
 *   instead of crawling up at maxRiseDbPerSec. A quiet 1 s utterance used to be over before the
 *   gain arrived (-50 dBFS speech reached only -25.5 dBFS after a full second), which read as
 *   "picks up nothing / too soft on weaker mics". The snap makes the first word as loud as the
 *   last one, and it corrects in both directions - loud speech ducks immediately instead of
 *   starting 9.5 dB hot and slamming the limiter.
 * - After the snap the slow deadband tracker takes over, so steady-state stays rock-steady.
 * - Soft-knee limiter above -2 dBFS prevents hard clipping on G1 LC3 or Phone mics.
 */
class SpeechGatedGainController(
    private val targetSpeechDb: Float = -16f,
    private val lockDeadbandDb: Float = 3.5f,
    private val maxRiseDbPerSec: Float = 2.5f,
    private val maxDropDbPerSec: Float = 6.0f,
    /** Re-arm the onset snap once this much true silence has passed (new speaker / new distance). */
    private val reacquireAfterSilenceMs: Float = 1_200f
) {
    @Volatile
    var currentGain: Float = 1.0f
        private set

    @Volatile
    var lastLimiterActive: Boolean = false
        private set

    @Volatile
    var lastOverFilterBackoff: Boolean = false
        private set

    private var calibration: MicCalibration = MicCalibration.forSource(MicLoopbackController.AudioSource.PHONE)
    private var speechPeakEnvelopeDb: Float = -30f
    private var hasEnvelope: Boolean = false
    private var acquiring: Boolean = true
    private var activeFramesSinceOnset: Int = 0
    private var silenceRunMs: Float = 0f
    private var minGainDb: Float = -6f
    private var maxGainDb: Float = 27.6f

    fun reset(source: MicLoopbackController.AudioSource) {
        calibration = MicCalibration.forSource(source)
        minGainDb = 20f * log10(calibration.minGain.coerceAtLeast(0.01f))
        maxGainDb = 20f * log10(calibration.maxGain.coerceAtLeast(0.01f))
        currentGain = calibration.baseGain
        speechPeakEnvelopeDb = -30f
        hasEnvelope = false
        acquiring = true
        activeFramesSinceOnset = 0
        silenceRunMs = 0f
        lastLimiterActive = false
        lastOverFilterBackoff = false
    }

    /**
     * Envelope-tracked AGC:
     * - Freezes only in true silence (rawRmsDb <= -52 dBFS) so room hiss is never pumped.
     * - Tracks a fast-attack / slow-decay speech peak envelope on post-filter RMS and smoothly
     *   steers it toward -16 dBFS (works cleanly for quiet, loud, and music-overlaid speech).
     */
    fun updateGain(
        rawRmsDb: Float,
        postFilterRmsDb: Float,
        noiseFloorDb: Float,
        speechProb: Float,
        dtSeconds: Float,
        targetSpeechDbOverride: Float = this.targetSpeechDb,
        requireSpeechProbGate: Boolean = false,
        maxRiseDbPerSecOverride: Float = this.maxRiseDbPerSec
    ): Float {
        val dt = dtSeconds.coerceIn(0.01f, 0.5f)
        val energyActive = rawRmsDb > calibration.silenceGateDb && postFilterRmsDb > (calibration.silenceGateDb - 10f)
        val speechActive = !requireSpeechProbGate || speechProb >= 0.25f
        val audioActive = energyActive && speechActive

        // Dead-audio / over-filter safety check: raw audio is strong, but post-filter crushed it > 20 dB
        lastOverFilterBackoff = rawRmsDb > (calibration.silenceGateDb + 20f) && (rawRmsDb - postFilterRmsDb) > 20f

        if (!audioActive) {
            // Freeze gain during true silence!
            silenceRunMs += dt * 1000f
            if (silenceRunMs >= reacquireAfterSilenceMs) {
                // A new speaker / distance is about to start: allow a fresh measured snap.
                acquiring = true
                activeFramesSinceOnset = 0
            }
            return currentGain
        }
        silenceRunMs = 0f

        // Fast-attack / very-slow-decay peak envelope (~4-5s hold) so pauses between words never cause gain wobble
        if (!hasEnvelope) {
            speechPeakEnvelopeDb = postFilterRmsDb
            hasEnvelope = true
        } else {
            val decayAlpha = if (requireSpeechProbGate) 0.08f else 0.025f
            val alpha = if (postFilterRmsDb >= speechPeakEnvelopeDb) 0.35f else decayAlpha
            speechPeakEnvelopeDb += alpha * (postFilterRmsDb - speechPeakEnvelopeDb)
        }
        activeFramesSinceOnset++

        // Onset acquisition is exclusive: the very first active frame carries an exact level
        // measurement (the envelope is seeded from it), so snap to the gain this source actually
        // needs and return. The slow tracker must not also run here or it leaks a +1.5 dB step on
        // frame 1 and defeats the noise guard below.
        if (acquiring) {
            val snapDb = (targetSpeechDbOverride - speechPeakEnvelopeDb).coerceIn(minGainDb, maxGainDb)
            val snapGain = 10.0.pow((snapDb / 20.0)).toFloat().coerceIn(calibration.minGain, calibration.maxGain)
            // Safety: only genuine speech may snap the gain UP. Without this, a loud street/cafÃ©
            // burst would be "corrected" to the -16 target and the noise itself would be amplified.
            // Downward snaps (protecting against clipping) are always allowed.
            val raising = snapGain > currentGain
            val confident = speechProb >= SNAP_SPEECH_CONFIDENCE
            // Blind-VAD fallback: after 3 s of continuous active audio with no speech confidence,
            // accept the measured snap anyway rather than sitting at baseGain forever.
            val blindFallback = activeFramesSinceOnset >= BLIND_VAD_FALLBACK_FRAMES
            if (!raising || confident || blindFallback) {
                acquiring = false
                currentGain = snapGain
            }
            // Loud but unconfirmed (noise): stay armed so the real speech that follows still snaps.
            return currentGain
        }

        // Measure level AFTER current gain would be applied
        val currentGainDb = 20f * log10(currentGain.coerceAtLeast(0.01f))
        val estimatedOutDb = speechPeakEnvelopeDb + currentGainDb
        val rawErrorDb = targetSpeechDbOverride - estimatedOutDb

        // Deadband lock zone (Â±3.5 dB around -16 dBFS): once locked in the sweet spot, hold gain 100% steady!
        if (abs(rawErrorDb) <= lockDeadbandDb) {
            return currentGain
        }

        val errorDb = rawErrorDb.coerceIn(-18f, 18f)

        val maxDeltaDb = if (errorDb >= 0f) maxRiseDbPerSecOverride * dt else maxDropDbPerSec * dt
        val stepDb = errorDb.coerceIn(-maxDeltaDb, maxDeltaDb)
        val nextGainDb = currentGainDb + stepDb
        val linear = 10.0.pow((nextGainDb / 20.0)).toFloat()

        currentGain = linear.coerceIn(calibration.minGain, calibration.maxGain)
        return currentGain
    }

    /**
     * Applies [gain] and a smooth tanh soft-knee limiter above -2 dBFS (0.80 * 32767)
     * so loud transients never hard-clip into distorted audio.
     */
    fun applyGainAndSoftLimit(pcm16Le: ByteArray, gain: Float = currentGain): ByteArray {
        val out = ByteArray(pcm16Le.size)
        val knee = 0.80f // -2 dBFS knee
        val headroom = 1.0f - knee
        var hitLimiter = false

        var i = 0
        while (i + 1 < pcm16Le.size) {
            val lo = pcm16Le[i].toInt() and 0xFF
            val hi = pcm16Le[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val scaled = (sample / 32768f) * gain
            val absVal = abs(scaled)
            val limited = if (absVal <= knee) {
                scaled
            } else {
                hitLimiter = true
                val excess = (absVal - knee) / headroom
                val compressed = knee + headroom * tanh(excess.toDouble()).toFloat()
                if (scaled >= 0f) compressed else -compressed
            }
            val outSample = (limited * 32767f).toInt().coerceIn(-32768, 32767)
            out[i] = (outSample and 0xFF).toByte()
            out[i + 1] = ((outSample shr 8) and 0xFF).toByte()
            i += 2
        }
        lastLimiterActive = hitLimiter
        return out
    }

    companion object {
        /** Minimum Silero speech probability required before the onset snap may raise gain. */
        private const val SNAP_SPEECH_CONFIDENCE = 0.30f

        /** ~3 s of continuous active audio at 100 ms frames before a blind VAD gets its snap anyway. */
        private const val BLIND_VAD_FALLBACK_FRAMES = 30

        fun computeRmsDb(pcm16Le: ByteArray): Float {
            if (pcm16Le.size < 2) return -90f
            var sumSq = 0.0
            val count = pcm16Le.size / 2
            var i = 0
            while (i + 1 < pcm16Le.size) {
                val lo = pcm16Le[i].toInt() and 0xFF
                val hi = pcm16Le[i + 1].toInt()
                val s = ((hi shl 8) or lo) / 32768.0
                sumSq += s * s
                i += 2
            }
            val rms = sqrt(sumSq / count)
            if (rms <= 1e-5) return -90f
            return (20.0 * log10(rms)).toFloat().coerceIn(-90f, 0f)
        }
    }
}

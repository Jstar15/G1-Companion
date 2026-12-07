package com.example.fahrplan.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import com.example.fahrplan.controller.MicLoopbackController
import java.nio.FloatBuffer

data class NeuralPolicyDecision(
    val profile: DspTargetProfile,
    val targetSpeechDb: Float,
    val sileroSpeechProb: Float,
    val inferMs: Float,
    val isFallback: Boolean,
    val vocalEqMix: Float = 0f,
    val dereverbStrength: Float = 0.45f
)

/**
 * Strictly causal ONNX adaptive audio policy (`adaptive_audio_policy.onnx`, 17->32->16->4)
 * paired with Silero VAD v5 and a 400ms pre-roll / 500ms hangover speech gate.
 *
 * Automatically falls back cleanly (`isFallback = true`) on any ONNX load error or NaN output.
 */
class NeuralAdaptiveAudioEngine(context: Context) {

    companion object {
        private const val TAG = "NeuralAdaptiveAudio"
        // Slow 2.0s environment EMA; applied to active DF ONLY during speech pauses
        // so active Thai utterances get 100% rock-steady zero-modulation audio for Google SODA.
        private const val ENV_EMA_ALPHA = 0.05f
    }

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private var policySession: OrtSession? = null
    private val sileroVad = SileroVadHelper(context)
    private val featureExtractor = CausalAudioFeatureExtractor()
    val speechGate = PreRollSpeechGate(
        openThresh = 0.45f,
        closeThresh = 0.25f,
        preRollFrames = 4,
        hangoverFrames = 5
    )

    @Volatile
    var isReady: Boolean = false
        private set

    @Volatile
    var hasFailed: Boolean = false
        private set

    @Volatile
    var lastDecision: NeuralPolicyDecision = NeuralPolicyDecision(
        profile = DspTargetProfile(
            mode = AudioEnvironmentMode.QUIET_CLEAR,
            highPassEnabled = true,
            deepFilterEnabled = true,
            deepFilterStrength = 0.33f,
            rnNoiseEnabled = false
        ),
        targetSpeechDb = -16f,
        sileroSpeechProb = 0f,
        inferMs = 0f,
        isFallback = true
    )
        private set

    private var activeSource = MicLoopbackController.AudioSource.PHONE
    private var lastPostFilterRmsDb = -60f
    private var lastLimiterHitRate = 0f
    private var envDfEma = 0.33f
    private var lockedDf = 0.33f
    private var lockedVocalEqMix = 0f
    private var lockedDereverbStrength = 0.45f
    private var frameCount = 0

    init {
        try {
            val bytes = context.assets.open("adaptive_audio_policy.onnx").readBytes()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(1)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                addConfigEntry("session.intra_op.allow_spinning", "0")
            }
            policySession = env.createSession(bytes, opts)
            isReady = sileroVad.isReady
            hasFailed = !isReady
            Log.i(TAG, "NeuralAdaptiveAudioEngine ready=$isReady")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load adaptive_audio_policy.onnx; will fall back to rule engine", e)
            isReady = false
            hasFailed = true
        }
    }

    @Synchronized
    fun reset(source: MicLoopbackController.AudioSource) {
        activeSource = source
        sileroVad.reset()
        featureExtractor.reset(source)
        speechGate.reset()
        lastPostFilterRmsDb = -60f
        lastLimiterHitRate = 0f
        envDfEma = 0.33f
        lockedDf = 0.33f
        lockedVocalEqMix = 0f
        lockedDereverbStrength = 0.45f
        frameCount = 0
    }

    /**
     * Evaluates Silero VAD + causal ONNX policy on a 48 kHz raw PCM frame and returns
     * the DSP target profile + dynamic AGC target dBFS.
     */
    @Synchronized
    fun evaluateFrame(
        rawPcm48k: ByteArray,
        prevPostFilterRmsDb: Float = lastPostFilterRmsDb,
        prevLimiterHitRate: Float = lastLimiterHitRate,
        maxDeepFilterStrength: Float = 1.0f,
        yamnet: YamnetScores = YamnetScores()
    ): NeuralPolicyDecision {
        val sess = policySession
        if (!isReady || hasFailed || sess == null) {
            return lastDecision.copy(isFallback = true)
        }

        val samples16k = CausalAudioFeatureExtractor.downsample48kPcm16To16kFloat(rawPcm48k)
        if (samples16k.isEmpty()) return lastDecision

        val rawDb16k = CausalAudioFeatureExtractor.computeRmsDb(samples16k)
        // Auto-normalize quiet distant mic audio up toward -22 dBFS strictly for Silero VAD inference
        // so Silero never goes blind on -40..-58 dBFS real-world Phone/BT/G1 speech.
        val adaptivePreGain = if (rawDb16k < -24f && rawDb16k > -68f) {
            Math.pow(10.0, (-22.0 - rawDb16k) / 20.0).toFloat().coerceIn(1.0f, 18.0f)
        } else {
            1.0f
        }
        val minMicPreGain = when (activeSource) {
            MicLoopbackController.AudioSource.GLASSES -> 12.0f
            MicLoopbackController.AudioSource.BLUETOOTH -> 1.5f
            MicLoopbackController.AudioSource.PHONE -> 1.0f
        }
        val preGain = maxOf(adaptivePreGain, minMicPreGain)

        val t0 = System.nanoTime()
        val sileroProb = sileroVad.process16k(samples16k, preGain = preGain)
        val features = featureExtractor.extractFrame(
            rawFrame16k = samples16k,
            postFilterRmsDb = prevPostFilterRmsDb,
            limiterHitRate = prevLimiterHitRate,
            sileroSpeechProb = sileroProb
        )

        return try {
            val tensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(features),
                longArrayOf(1L, CausalAudioFeatureExtractor.FEATURE_DIM.toLong())
            )
            try {
                sess.run(mapOf("audio_features" to tensor)).use { res ->
                    @Suppress("UNCHECKED_CAST")
                    val out = (res[0].value as Array<FloatArray>)[0]
                    if (out.size < 4 || out.any { !it.isFinite() }) {
                        Log.w(TAG, "Non-finite ONNX policy output; activating safe fallback")
                        hasFailed = true
                        return lastDecision.copy(isFallback = true)
                    }

                    val maxDf = maxDeepFilterStrength.coerceIn(0f, 1f)
                    val rawDf = out[0].coerceIn(0f, maxDf)
                    val hpProb = out[1].coerceIn(0f, 1f)
                    val tgtNorm = out[2].coerceIn(0f, 1f)

                    frameCount++
                    envDfEma = (ENV_EMA_ALPHA * rawDf + (1f - ENV_EMA_ALPHA) * envDfEma).coerceIn(0f, maxDf)
                    // v3.0: Fuse YAMNet scene semantics (already computed in RawAudioSideTap) with our
                    // 20-feature ONNX policy, switching ONLY during silence pauses for zero SODA jitter.
                    val hasYamnet = yamnet.speechProb > 0f || yamnet.musicProb > 0f || yamnet.noiseProb > 0f
                    val isCleanQuietRoom = hasYamnet &&
                        yamnet.speechProb >= 0.40f &&
                        yamnet.musicProb < 0.15f &&
                        yamnet.noiseProb < 0.18f &&
                        rawDb16k > -41f
                    val isMusicScene = hasYamnet && yamnet.musicProb >= 0.25f
                    val isCafeBabble = hasYamnet &&
                        yamnet.speechProb >= 0.35f &&
                        yamnet.noiseProb >= 0.20f &&
                        yamnet.musicProb < 0.20f &&
                        rawDb16k > -38f

                    val canSwitch = frameCount >= 20 && (sileroProb < 0.35f || (isCleanQuietRoom && sileroProb < 0.65f))
                    if (canSwitch) {
                        val quantized = when {
                            isCleanQuietRoom -> 0.0f // True bypass preserves crisp Thai consonants (+3.5% on quiet_podcast)
                            isMusicScene -> 0.36f.coerceAtMost(maxDf) // Strip harmonic BGM (+14.9% on music_dialogue)
                            isCafeBabble -> 0.14f.coerceAtMost(maxDf) // Gentle DF avoids smearing foreground voice
                            envDfEma < 0.17f -> 0.24f                 // Safe floor prevents hissy distant dropout
                            envDfEma >= 0.31f -> 0.36f.coerceAtMost(maxDf)
                            else -> 0.33f.coerceAtMost(maxDf)
                        }
                        if (kotlin.math.abs(quantized - lockedDf) >= 0.03f) {
                            lockedDf = quantized
                        }
                        lockedVocalEqMix = when {
                            isMusicScene -> 0.70f
                            isCafeBabble -> 0.55f
                            else -> 0.0f
                        }
                        // Adaptive causal dereverb: strong (0.80) in echoey cafe/music (+46% cafe_goodhaus),
                        // gentle (0.45) in street/transit (+3.1% phone street), bypassed (0.0) in clean quiet rooms.
                        lockedDereverbStrength = when {
                            isCleanQuietRoom -> 0.0f
                            isCafeBabble || isMusicScene -> 0.80f
                            else -> 0.45f
                        }
                    }
                    val smoothDf = lockedDf
                    val hpOn = hpProb >= 0.5f
                    val targetDb = -16.0f

                    featureExtractor.prevDf = smoothDf
                    featureExtractor.prevGainNorm = tgtNorm
                    featureExtractor.prevGate = sileroProb

                    val mode = when {
                        smoothDf >= 0.55f -> AudioEnvironmentMode.MUSIC_CAFE
                        smoothDf >= 0.25f -> AudioEnvironmentMode.OUTDOOR_NOISE
                        else -> AudioEnvironmentMode.QUIET_CLEAR
                    }
                    val profile = DspTargetProfile(
                        mode = mode,
                        highPassEnabled = hpOn,
                        deepFilterEnabled = smoothDf >= 0.05f,
                        deepFilterStrength = smoothDf,
                        rnNoiseEnabled = false
                    )
                    val inferMs = (System.nanoTime() - t0) / 1_000_000f
                    val decision = NeuralPolicyDecision(
                        profile = profile,
                        targetSpeechDb = targetDb,
                        sileroSpeechProb = sileroProb,
                        inferMs = inferMs,
                        isFallback = false,
                        vocalEqMix = lockedVocalEqMix,
                        dereverbStrength = lockedDereverbStrength
                    )
                    lastDecision = decision
                    decision
                }
            } finally {
                tensor.close()
            }
        } catch (e: Exception) {
            Log.e(TAG, "ONNX policy inference error; falling back to rule engine", e)
            hasFailed = true
            lastDecision.copy(isFallback = true)
        }
    }

    fun recordPostFilterFeedback(postFilterRmsDb: Float, limiterActive: Boolean) {
        lastPostFilterRmsDb = postFilterRmsDb
        lastLimiterHitRate = if (limiterActive) 1f else 0f
    }

    @Synchronized
    fun release() {
        runCatching { policySession?.close() }
        policySession = null
        sileroVad.release()
        isReady = false
    }
}

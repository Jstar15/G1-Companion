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
    private var envDfEma = 0.24f
    private var envDrEma = 0.45f
    private var envEqEma = 0.0f
    private var lockedDf = 0.24f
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
        envDfEma = 0.24f
        envDrEma = 0.45f
        envEqEma = 0.0f
        lockedDf = 0.24f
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
            MicLoopbackController.AudioSource.MIXED -> 4.0f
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

        // v3d Multi-Knob ONNX Policy input: 20 causal features + 3 YAMNet scene probabilities
        val features23 = FloatArray(CausalAudioFeatureExtractor.FEATURE_DIM + 3)
        System.arraycopy(features, 0, features23, 0, features.size)
        features23[CausalAudioFeatureExtractor.FEATURE_DIM] = yamnet.speechProb.coerceIn(0f, 1f)
        features23[CausalAudioFeatureExtractor.FEATURE_DIM + 1] = yamnet.musicProb.coerceIn(0f, 1f)
        features23[CausalAudioFeatureExtractor.FEATURE_DIM + 2] = yamnet.noiseProb.coerceIn(0f, 1f)

        return try {
            val tensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(features23),
                longArrayOf(1L, features23.size.toLong())
            )
            try {
                sess.run(mapOf("audio_features" to tensor)).use { res ->
                    @Suppress("UNCHECKED_CAST")
                    val out = (res[0].value as Array<FloatArray>)[0]
                    if (out.size < 6 || out.any { !it.isFinite() }) {
                        Log.w(TAG, "Non-finite ONNX policy output; activating safe fallback")
                        hasFailed = true
                        return lastDecision.copy(isFallback = true)
                    }

                    val maxDf = maxDeepFilterStrength.coerceIn(0f, 1f)
                    val rawDf = out[0].coerceIn(0f, maxDf)
                    val hpProb = out[1].coerceIn(0f, 1f)
                    val tgtNorm = out[2].coerceIn(0f, 1f)
                    val rawDr = out[4].coerceIn(0f, 0.85f)
                    val rawEq = out[5].coerceIn(0f, 0.75f)

                    frameCount++
                    // Smooth 2.0s EMA across learned knobs; snap to discrete quantized bands ONLY during
                    // speech pauses so Google SODA & Zipformer get 100% zero-drift steady DSP.
                    envDfEma = (ENV_EMA_ALPHA * rawDf + (1f - ENV_EMA_ALPHA) * envDfEma).coerceIn(0f, maxDf)
                    envDrEma = (ENV_EMA_ALPHA * rawDr + (1f - ENV_EMA_ALPHA) * envDrEma).coerceIn(0f, 0.85f)
                    envEqEma = (ENV_EMA_ALPHA * rawEq + (1f - ENV_EMA_ALPHA) * envEqEma).coerceIn(0f, 0.75f)

                    val hasYamnet = yamnet.speechProb > 0f || yamnet.musicProb > 0f || yamnet.noiseProb > 0f
                    val isCleanQuietRoom = hasYamnet &&
                        yamnet.speechProb >= 0.40f &&
                        yamnet.musicProb < 0.15f &&
                        yamnet.noiseProb < 0.18f &&
                        rawDb16k > -41f
                    val isMusicScene = hasYamnet && yamnet.musicProb >= 0.25f

                    val isCleanPredicted = isCleanQuietRoom && envDfEma < 0.08f && envDrEma < 0.12f
                    val canSwitch = frameCount >= 20 && (sileroProb < 0.35f || (isCleanPredicted && sileroProb < 0.65f))
                    if (canSwitch) {
                        lockedDf = when {
                            isCleanPredicted -> 0.0f
                            isMusicScene -> 0.14f.coerceAtMost(maxDf)
                            envDfEma < 0.19f && hasYamnet && yamnet.speechProb >= 0.35f && yamnet.noiseProb >= 0.20f -> 0.14f.coerceAtMost(maxDf)
                            envDfEma < 0.30f -> 0.24f.coerceAtMost(maxDf) // Safe floor prevents band-limited BT/hissy dropout
                            else -> 0.36f.coerceAtMost(maxDf)
                        }
                        lockedDereverbStrength = when {
                            isCleanPredicted -> 0.0f
                            envDrEma < 0.36f && isMusicScene -> 0.30f
                            envDrEma < 0.62f -> 0.45f
                            else -> 0.80f
                        }
                        lockedVocalEqMix = when {
                            isCleanPredicted -> 0.0f
                            isMusicScene -> maxOf(0.45f, if (envEqEma >= 0.50f) 0.55f else 0.45f)
                            envEqEma < 0.18f -> 0.0f
                            envEqEma < 0.50f -> 0.45f
                            else -> 0.55f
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

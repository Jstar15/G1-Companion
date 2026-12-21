package com.jstar.g1companion.transcribe

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import com.jstar.g1companion.download.SpokenLangIdModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.exp

/**
 * On-device acoustic language ID for Walkie Talkie Auto mode, restricted to the languages the user
 * configured.
 *
 * Runs Whisper-tiny's encoder plus ONE decoder step after `<|startoftranscript|>`, then compares the
 * language-token logits of only the allowed languages. Restricting to the configured pair (instead of
 * taking the top of ~99 languages) is what makes it reliable: most top-1 errors landed on unrelated
 * languages. It works for any pair Whisper supports, not just Thai/English.
 *
 * When the model is not installed [classify] returns null and callers fall back to the text arbiter.
 */
class SpokenLanguageClassifier(private val context: Context) {

    private class Engine(
        val env: OrtEnvironment,
        val encoder: OrtSession,
        val decoder: OrtSession,
        val languageTokenByCode: Map<String, Int>,
        val sotToken: Long
    )

    private val heads: List<LanguagePairHead> by lazy { LanguagePairHead.loadAll(context) }
    private val lock = Mutex()
    private var engine: Engine? = null
    @Volatile private var released = false

    fun isAvailable(): Boolean = SpokenLangIdModel.isDownloaded(context)

    /**
     * Probabilities over [allowedCodes] (2-letter codes, softmax over just those) for mono PCM16 at
     * [sampleRate]. [bias] adds a per-language logit offset before the softmax. Null when the model is
     * missing, the clip is too short, or a code is not a Whisper language.
     */
    suspend fun classify(
        pcm16: ByteArray,
        sampleRate: Int,
        allowedCodes: List<String>,
        bias: Map<String, Float> = emptyMap(),
        useTrainedHead: Boolean = false
    ): Map<String, Float>? = withContext(Dispatchers.Default) {
        val samples = toMono16k(pcm16, sampleRate) ?: return@withContext null
        if (samples.size < MIN_SAMPLES) return@withContext null
        val codes = allowedCodes.map { it.take(2).lowercase() }.distinct()
        if (codes.size < 2) return@withContext null
        lock.withLock {
            try {
                if (released) return@withLock null
                if (!isAvailable()) {
                    closeEngine()
                    return@withLock null
                }
                val e = engine ?: load() ?: return@withLock null
                // Optional trained head for exactly this pair (beta; off by default, see Walkie settings).
                if (useTrainedHead) heads.firstOrNull { it.covers(codes) }?.let { head ->
                    return@withLock headProbabilities(e, head, samples)
                }
                val tokens = codes.map { e.languageTokenByCode[it] ?: return@withLock null }
                val logits = firstStepLogits(e, samples)
                val adjusted = codes.mapIndexed { i, code -> logits[tokens[i]] + (bias[code] ?: 0f) }
                val top = adjusted.max()
                val exps = adjusted.map { exp((it - top).toDouble()) }
                val sum = exps.sum()
                codes.indices.associate { codes[it] to (exps[it] / sum).toFloat() }
            } catch (t: Throwable) {
                Log.w(TAG, "Language ID failed: ${t.message}")
                null
            }
        }
    }

    private fun headProbabilities(e: Engine, head: LanguagePairHead, samples: FloatArray): Map<String, Float> {
        val mel = WhisperLogMel.compute(samples)
        OnnxTensor.createTensor(
            e.env, FloatBuffer.wrap(mel),
            longArrayOf(1, WhisperLogMel.N_MELS.toLong(), WhisperLogMel.N_FRAMES.toLong())
        ).use { melTensor ->
            e.encoder.run(mapOf("mel" to melTensor)).use { enc ->
                val k = (enc.get("n_layer_cross_k").get() as OnnxTensor).floatBuffer
                val v = (enc.get("n_layer_cross_v").get() as OnnxTensor).floatBuffer
                val features = LanguagePairHead.pool(k, v, LanguagePairHead.validFrames(samples.size))
                return head.probabilities(features)
            }
        }
    }

    private fun firstStepLogits(e: Engine, samples: FloatArray): FloatArray {
        val mel = WhisperLogMel.compute(samples)
        val melTensor = OnnxTensor.createTensor(
            e.env, FloatBuffer.wrap(mel),
            longArrayOf(1, WhisperLogMel.N_MELS.toLong(), WhisperLogMel.N_FRAMES.toLong())
        )
        val tokenTensor = OnnxTensor.createTensor(e.env, LongBuffer.wrap(longArrayOf(e.sotToken)), longArrayOf(1, 1))
        val offsetTensor = OnnxTensor.createTensor(e.env, LongBuffer.wrap(longArrayOf(0L)), longArrayOf(1))
        val cacheShape = longArrayOf(4, 1, 448, 384)
        val cacheSize = 4 * 448 * 384
        val selfK = OnnxTensor.createTensor(e.env, FloatBuffer.wrap(FloatArray(cacheSize)), cacheShape)
        val selfV = OnnxTensor.createTensor(e.env, FloatBuffer.wrap(FloatArray(cacheSize)), cacheShape)
        try {
            e.encoder.run(mapOf("mel" to melTensor)).use { enc ->
                val crossK = enc.get("n_layer_cross_k").get() as OnnxTensor
                val crossV = enc.get("n_layer_cross_v").get() as OnnxTensor
                e.decoder.run(
                    mapOf(
                        "tokens" to tokenTensor,
                        "in_n_layer_self_k_cache" to selfK,
                        "in_n_layer_self_v_cache" to selfV,
                        "n_layer_cross_k" to crossK,
                        "n_layer_cross_v" to crossV,
                        "offset" to offsetTensor
                    )
                ).use { dec ->
                    @Suppress("UNCHECKED_CAST")
                    val logits = (dec.get("logits").get() as OnnxTensor).value as Array<Array<FloatArray>>
                    return logits[0][logits[0].size - 1]
                }
            }
        } finally {
            melTensor.close(); tokenTensor.close(); offsetTensor.close(); selfK.close(); selfV.close()
        }
    }

    private fun load(): Engine? {
        val bundle = SpokenLangIdModel.resolve(context) ?: return null
        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) }
        val encoder = env.createSession(bundle.encoder.absolutePath, opts)
        val decoder = env.createSession(bundle.decoder.absolutePath, opts)
        val meta = encoder.metadata.customMetadata
        val codes = meta["all_language_codes"]?.split(',') ?: return null
        val tokens = meta["all_language_tokens"]?.split(',')?.map { it.trim().toInt() } ?: return null
        if (codes.size != tokens.size) return null
        val sot = meta["sot"]?.trim()?.toLongOrNull() ?: return null
        return Engine(env, encoder, decoder, codes.map { it.trim() }.zip(tokens).toMap(), sot).also { engine = it }
    }

    private fun closeEngine() {
        engine?.let {
            runCatching { it.encoder.close() }
            runCatching { it.decoder.close() }
        }
        engine = null
    }

    suspend fun release() {
        lock.withLock {
            released = true
            closeEngine()
        }
    }

    companion object {
        private const val TAG = "SpokenLangId"
        private const val MIN_SAMPLES = 16_000 // 1 s: shorter clips are too unreliable to trust
        private const val MAX_SAMPLES = 16_000 * 8

        /** PCM16 mono at [sampleRate] -> float [-1, 1] at 16 kHz using a box filter. */
        internal fun toMono16k(pcm16: ByteArray, sampleRate: Int): FloatArray? {
            if (sampleRate < 16_000 || pcm16.size < 2) return null
            val total = pcm16.size / 2
            val ratio = sampleRate / 16_000.0
            val outLen = minOf((total / ratio).toInt(), MAX_SAMPLES)
            if (outLen <= 0) return null
            // Take the most recent MAX_SAMPLES worth when the clip is longer.
            val skip = ((total / ratio).toInt() - outLen).coerceAtLeast(0)
            val out = FloatArray(outLen)
            for (i in 0 until outLen) {
                val start = ((i + skip) * ratio).toInt()
                val end = minOf(((i + skip + 1) * ratio).toInt().coerceAtLeast(start + 1), total)
                var sum = 0f
                var n = 0
                for (j in start until end) {
                    val lo = pcm16[j * 2].toInt() and 0xFF
                    val hi = pcm16[j * 2 + 1].toInt()
                    sum += ((hi shl 8) or lo).toShort() / 32768f
                    n++
                }
                out[i] = if (n > 0) sum / n else 0f
            }
            return out
        }
    }
}

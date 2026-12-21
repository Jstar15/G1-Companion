package com.jstar.g1companion.transcribe

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Tiny trained classifier for ONE language pair on top of Whisper-tiny encoder features.
 *
 * Feature = mean over the valid audio frames of the encoder's cross-attention K then V
 * ([layer][dim], 4 x 384 each = 3072 floats). The head is a standardised logistic regression
 * (or a one-hidden-layer MLP) stored as a small JSON asset: `lid_heads/head_<a>_<b>.json`.
 * Pairs without an asset keep using the generic restricted-logit path.
 */
internal class LanguagePairHead private constructor(
    val languages: List<String>,
    private val positive: String,
    private val mean: FloatArray,
    private val std: FloatArray,
    private val weights: FloatArray,
    private val bias: Float,
    private val mlp: Mlp?
) {
    private class Mlp(val w1: Array<FloatArray>, val b1: FloatArray, val w2: FloatArray, val b2: Float)

    val featureDim: Int get() = mean.size

    fun covers(codes: List<String>): Boolean =
        codes.size == languages.size && codes.toSet() == languages.toSet()

    /** Probability of each language (sums to 1). */
    fun probabilities(features: FloatArray): Map<String, Float> {
        require(features.size == mean.size) { "feature size ${features.size} != ${mean.size}" }
        val x = FloatArray(features.size) { (features[it] - mean[it]) / std[it] }
        val z = if (mlp == null) {
            var acc = bias
            for (i in x.indices) acc += x[i] * weights[i]
            acc
        } else {
            var acc = mlp.b2
            for (h in mlp.w1.indices) {
                var s = mlp.b1[h]
                val row = mlp.w1[h]
                for (i in x.indices) s += x[i] * row[i]
                if (s > 0f) acc += s * mlp.w2[h]
            }
            acc
        }
        val pPositive = (1.0 / (1.0 + exp(-z.toDouble()))).toFloat()
        val other = languages.first { it != positive }
        return mapOf(positive to pPositive, other to 1f - pPositive)
    }

    companion object {
        const val DIM_PER_LAYER = 384
        const val LAYERS = 4
        const val ENCODER_FRAMES = 1500
        private const val SAMPLES_PER_FRAME = 320 // 30 s / 1500 frames at 16 kHz

        /** Encoder frames that cover real audio (the rest of the 30 s window is padding). */
        fun validFrames(sampleCount: Int): Int =
            minOf(ENCODER_FRAMES, (sampleCount + SAMPLES_PER_FRAME - 1) / SAMPLES_PER_FRAME).coerceAtLeast(1)

        /**
         * Mean-pools `n_layer_cross_k` / `n_layer_cross_v` (each laid out [4][1][1500][384]) over the
         * first [valid] frames into [K layers..., V layers...] (3072 floats).
         */
        fun pool(crossK: FloatBuffer, crossV: FloatBuffer, valid: Int): FloatArray {
            val out = FloatArray(2 * LAYERS * DIM_PER_LAYER)
            for ((part, buf) in listOf(crossK, crossV).withIndex()) {
                for (l in 0 until LAYERS) {
                    val dst = (part * LAYERS + l) * DIM_PER_LAYER
                    for (t in 0 until valid) {
                        val base = (l * ENCODER_FRAMES + t) * DIM_PER_LAYER
                        for (d in 0 until DIM_PER_LAYER) out[dst + d] += buf.get(base + d)
                    }
                    for (d in 0 until DIM_PER_LAYER) out[dst + d] = out[dst + d] / valid
                }
            }
            return out
        }

        fun fromJson(json: String): LanguagePairHead {
            val o = JSONObject(json)
            val langs = o.getJSONArray("languages").let { a -> List(a.length()) { a.getString(it) } }
            val mean = floats(o.getJSONArray("mean"))
            val std = floats(o.getJSONArray("std")).also { s -> for (i in s.indices) if (s[i] < 1e-8f) s[i] = 1f }
            val positive = o.optString("positive", langs.first())
            return if (o.optString("type", "logistic") == "mlp") {
                val w1 = o.getJSONArray("w1").let { a -> Array(a.length()) { floats(a.getJSONArray(it)) } }
                LanguagePairHead(
                    langs, positive, mean, std, FloatArray(0), 0f,
                    Mlp(w1, floats(o.getJSONArray("b1")), floats(o.getJSONArray("w2")), o.getDouble("b2").toFloat())
                )
            } else {
                LanguagePairHead(langs, positive, mean, std, floats(o.getJSONArray("weights")), o.getDouble("bias").toFloat(), null)
            }
        }

        /** Loads every JSON asset in the lid_heads folder; a malformed file is skipped. */
        fun loadAll(context: Context): List<LanguagePairHead> {
            val names = runCatching { context.assets.list("lid_heads")?.toList() }.getOrNull().orEmpty()
            return names.filter { it.endsWith(".json") }.mapNotNull { name ->
                runCatching {
                    fromJson(context.assets.open("lid_heads/$name").bufferedReader().use { it.readText() })
                }.getOrNull()
            }
        }

        private fun floats(a: JSONArray): FloatArray = FloatArray(a.length()) { a.getDouble(it).toFloat() }
    }
}

package com.jstar.g1companion.translator

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Locale

object ErrorCodes {
    const val ERROR_LOADING_MODEL = 100
    const val ERROR_EXECUTING_MODEL = 101
}

data class CustomLocale(val code: String) {
    val locale: Locale = Locale.forLanguageTag(code.replace("_", "-"))

    fun getDisplayNameWithoutTTS(): String {
        return locale.getDisplayName(locale).replaceFirstChar { it.uppercase() }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CustomLocale) return false
        return code == other.code
    }

    override fun hashCode(): Int = code.hashCode()
}

data class TokenizerResult(val inputIDs: IntArray, val attentionMask: IntArray)

object TensorUtils {
    @Throws(OrtException::class)
    fun convertIntArrayToTensor(env: OrtEnvironment, data: IntArray): OnnxTensor {
        val longData = LongArray(data.size) { data[it].toLong() }
        val shape = longArrayOf(1, data.size.toLong())
        return OnnxTensor.createTensor(env, LongBuffer.wrap(longData), shape)
    }

    @Throws(OrtException::class)
    fun createFloatTensorWithSingleValue(env: OrtEnvironment, value: Float, shape: LongArray): OnnxTensor {
        val size = shape.reduce { acc, l -> acc * l }.toInt()
        val data = FloatArray(size) { value }
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape)
    }

    @Throws(OrtException::class)
    fun createInt64TensorWithSingleValue(env: OrtEnvironment, value: Long, shape: LongArray): OnnxTensor {
        val size = shape.reduce { acc, l -> acc * l }.toInt()
        val data = LongArray(size) { value }
        return OnnxTensor.createTensor(env, LongBuffer.wrap(data), shape)
    }

    @Throws(OrtException::class)
    fun convertBooleanToTensor(env: OrtEnvironment, value: Boolean): OnnxTensor {
        return OnnxTensor.createTensor(env, booleanArrayOf(value))
    }
}

object NllbMapping {
    private val mapping = mapOf(
        "ar" to "arb_Arab",
        "bn" to "ben_Beng",
        "cs" to "ces_Latn",
        "da" to "dan_Latn",
        "de" to "deu_Latn",
        "el" to "ell_Grek",
        "en" to "eng_Latn",
        "es" to "spa_Latn",
        "fi" to "fin_Latn",
        "fr" to "fra_Latn",
        "gu" to "guj_Gujr",
        "he" to "heb_Hebr",
        "hi" to "hin_Deva",
        "hu" to "hun_Latn",
        "id" to "ind_Latn",
        "it" to "ita_Latn",
        "ja" to "jpn_Jpan",
        "km" to "khm_Khmr",
        "kn" to "kan_Knda",
        "ko" to "kor_Hang",
        "lo" to "lao_Laoo",
        "ml" to "mal_Mlym",
        "mr" to "mar_Deva",
        "ms" to "zsm_Latn",
        "my" to "mya_Mymr",
        "ne" to "npi_Deva",
        "nl" to "nld_Latn",
        "no" to "nob_Latn",
        "pa" to "pan_Guru",
        "pl" to "pol_Latn",
        "pt" to "por_Latn",
        "ro" to "ron_Latn",
        "ru" to "rus_Cyrl",
        "sv" to "swe_Latn",
        "ta" to "tam_Taml",
        "te" to "tel_Telu",
        "th" to "tha_Thai",
        "tl" to "tgl_Latn",
        "tr" to "tur_Latn",
        "uk" to "ukr_Cyrl",
        "ur" to "urd_Arab",
        "vi" to "vie_Latn",
        "zh" to "zho_Hans"
    )

    private val reverseMapping: Map<String, String> by lazy {
        mapping.entries.associate { (iso2, nllb) -> nllb to iso2 }
    }

    /** All NLLB language codes this build can translate (for UI pickers). */
    val supportedNllbCodes: List<String> get() = mapping.values.toList()

    fun getCode(isoCode: String): String {
        return mapping[isoCode.lowercase().take(2)] ?: "eng_Latn"
    }

    fun getIso2Code(nllbCode: String): String? {
        return reverseMapping[nllbCode] ?: nllbCode.split("_").firstOrNull()
    }
}

object AudioConverter {
    fun pcmToFloat(pcm: ByteArray): FloatArray {
        val floatArray = FloatArray(pcm.size / 2)
        for (i in floatArray.indices) {
            val low = pcm[i * 2].toInt() and 0xFF
            val high = pcm[i * 2 + 1].toInt() shl 8
            val sample = (high or low).toShort()
            floatArray[i] = sample.toFloat() / 32768.0f
        }
        return floatArray
    }

    fun pcmToFloat(pcm: ByteArray, output: FloatArray, offset: Int) {
        for (i in 0 until pcm.size / 2) {
            val low = pcm[i * 2].toInt() and 0xFF
            val high = pcm[i * 2 + 1].toInt() shl 8
            val sample = (high or low).toShort()
            output[offset + i] = sample.toFloat() / 32768.0f
        }
    }

    fun resample48To24(input: ByteArray): ByteArray {
        if (input.size < 4) return input
        val output = ByteArray(input.size / 2)
        for (i in 0 until output.size - 1 step 2) {
            output[i] = input[i * 2]
            output[i + 1] = input[i * 2 + 1]
        }
        return output
    }

    fun resample48To16(input: FloatArray): FloatArray {
        if (input.isEmpty()) return input
        val outputSize = input.size / 3
        if (outputSize <= 0) return FloatArray(0)
        val output = FloatArray(outputSize)
        for (i in 0 until outputSize) {
            output[i] = input[i * 3]
        }
        return output
    }
}

/**
 * NLLB-200's decoder prompt sequence.
 *
 * The decoder is conditioned on `[decoder_start_token_id, tgt_lang_id, ...]`. Feeding the language id
 * as the very first token (what this app used to do) skips the start token, shifts the prompt by one
 * position and corrupts the first generated token, because the KV-cache slot 0 is filled with the
 * wrong embedding.
 *
 * Step 1 therefore only seeds the cache with [DECODER_START_TOKEN] and its prediction is discarded;
 * step 2 feeds the target language id and its prediction is the first real output token.
 *
 * Pure Kotlin so the contract is unit-testable without ONNX.
 */
internal object NllbDecoderPrompt {
    /** `</s>` in the NLLB sentencepiece model, i.e. `decoder_start_token_id`. */
    const val DECODER_START_TOKEN = 2

    /** Only NLLB uses the `[BOS, tgt_lang_id]` prompt; MADLAD/SEAMLESS embed the language in the text. */
    fun usesLanguagePrompt(mode: Int, languageId: Int): Boolean =
        mode == NllbMode.NLLB_CACHE && languageId >= 0

    /** True when [step] only seeds the KV cache and its prediction must be thrown away. */
    fun isBootstrapStep(step: Int, mode: Int, languageId: Int): Boolean =
        step == 1 && usesLanguagePrompt(mode, languageId)

    /** True when the token predicted at [step] belongs in the output. */
    fun recordsOutput(step: Int, mode: Int, languageId: Int): Boolean =
        !isBootstrapStep(step, mode, languageId)

    /**
     * The input token for [step]: the decoder start token at step 1, the language id at step 2 (NLLB
     * only), and the previously generated token afterwards.
     */
    fun inputToken(step: Int, mode: Int, languageId: Int, previousToken: Int): Int = when {
        step == 1 -> DECODER_START_TOKEN
        isBootstrapStep(step - 1, mode, languageId) -> languageId
        else -> previousToken
    }
}

/** Mode ids shared with `Translator` (kept here so [NllbDecoderPrompt] stays dependency-free). */
internal object NllbMode {
    const val NLLB_CACHE = 6
    const val MADLAD_CACHE = 5
}

object OnnxKeys {    fun get(layer: Int, type: String, key: String): String {
        return "$type.$layer.$key" // Fallback, but should ideally be pre-cached
    }
    
    // Explicitly cache common ones used in loops
    private val cache = mutableMapOf<String, String>()
    init {
        for (i in 0 until 32) {
            cache["past_key_values.$i.decoder.key"] = "past_key_values.$i.decoder.key"
            cache["past_key_values.$i.decoder.value"] = "past_key_values.$i.decoder.value"
            cache["past_key_values.$i.encoder.key"] = "past_key_values.$i.encoder.key"
            cache["past_key_values.$i.encoder.value"] = "past_key_values.$i.encoder.value"
            cache["present.$i.decoder.key"] = "present.$i.decoder.key"
            cache["present.$i.decoder.value"] = "present.$i.decoder.value"
            cache["present.$i.encoder.key"] = "present.$i.encoder.key"
            cache["present.$i.encoder.value"] = "present.$i.encoder.value"
        }
    }
    
    fun getKey(layer: Int, prefix: String, suffix: String): String {
        val k = "$prefix.$layer.$suffix"
        return cache[k] ?: k
    }
}

object Utils {
    fun findMaxIndex(buffer: java.nio.FloatBuffer): Int {
        var max = -Float.MAX_VALUE
        var index = -1
        buffer.rewind()
        var i = 0
        while (buffer.hasRemaining()) {
            val v = buffer.get()
            if (v > max) {
                max = v
                index = i
            }
            i++
        }
        return index
    }
}

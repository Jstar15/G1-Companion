package com.example.fahrplan.translator

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import android.content.Context
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import java.util.Locale

object ErrorCodes {
    const val ERROR_LOADING_MODEL = 100
    const val ERROR_EXECUTING_MODEL = 101
    const val BOTH_RESULTS_FAIL = 102
    const val FIRST_RESULT_FAIL = 103
    const val SECOND_RESULT_FAIL = 104
    const val BOTH_RESULTS_SUCCESS = 105
    const val LANGUAGE_UNKNOWN = 106
    const val MISSED_ARGUMENT = 107
    const val SAFETY_NET_EXCEPTION = 108
    const val MISSED_CONNECTION = 109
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

    companion object {
        fun getInstance(code: String) = CustomLocale(code)
        
        fun containsLanguage(languages: List<CustomLocale>, language: CustomLocale): Boolean {
            return languages.any { it.code == language.code }
        }
    }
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

    fun extractValue(result: OrtSession.Result, name: String): Any {
        return result.get(name).get().value
    }

    fun createFloatTensor(env: OrtEnvironment, data: FloatArray, shape: LongArray): OnnxTensor {
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape)
    }

    fun createIntTensor(env: OrtEnvironment, data: IntArray, shape: LongArray): OnnxTensor {
        val longData = LongArray(data.size) { data[it].toLong() }
        return OnnxTensor.createTensor(env, LongBuffer.wrap(longData), shape)
    }

    fun createFloatTensorOptimized(env: OrtEnvironment, data: Array<Array<Array<FloatArray>>>, shape: LongArray): OnnxTensor {
        return OnnxTensor.createTensor(env, data)
    }

    fun flattenFloatArrayBatched(data: Array<FloatArray>, batchSize: Int): FloatArray {
        val rows = data.size
        val cols = data[0].size
        val flat = FloatArray(batchSize * rows * cols)
        for (b in 0 until batchSize) {
            for (i in 0 until rows) {
                System.arraycopy(data[i], 0, flat, (b * rows * cols) + (i * cols), cols)
            }
        }
        return flat
    }

    fun flattenIntArrayBatched(data: IntArray, batchSize: Int): IntArray {
        val flat = IntArray(batchSize * data.size)
        for (b in 0 until batchSize) {
            System.arraycopy(data, 0, flat, b * data.size, data.size)
        }
        return flat
    }

    fun batchTensor(data: Array<Array<FloatArray>>, batchSize: Int): Array<Array<Array<FloatArray>>> {
        return Array(batchSize) { data }
    }
}

object NllbMapping {
    private val mapping = mapOf(
        "en" to "eng_Latn",
        "es" to "spa_Latn",
        "fr" to "fra_Latn",
        "de" to "deu_Latn",
        "it" to "ita_Latn",
        "zh" to "zho_Hans",
        "ja" to "jpn_Jpan",
        "ko" to "kor_Hang",
        "th" to "tha_Thai",
        "ru" to "rus_Cyrl"
    )

    fun getCode(isoCode: String): String {
        return mapping[isoCode.lowercase().take(2)] ?: "eng_Latn"
    }
}

object WhisperMapping {
    val languages = arrayOf(
        "en", "zh", "de", "es", "ru", "ko", "fr", "ja", "pt", "tr",
        "pl", "ca", "nl", "ar", "sv", "it", "id", "hi", "fi", "vi",
        "he", "uk", "el", "ms", "cs", "ro", "da", "hu", "ta", "no",
        "th", "ur", "hr", "bg", "lt", "la", "mi", "ml", "cy", "sk",
        "te", "fa", "lv", "bn", "sr", "az", "sl", "kn", "et", "mk",
        "br", "eu", "is", "hy", "ne", "mn", "bs", "kk", "sq", "sw",
        "gl", "mr", "pa", "si", "km", "sn", "yo", "so", "af", "oc",
        "ka", "be", "tg", "sd", "gu", "am", "yi", "lo", "uz", "fo",
        "ht", "ps", "tk", "nn", "mt", "sa", "lb", "my", "bo", "tl",
        "mg", "as", "tt", "haw", "ln", "ha", "ba", "jw", "su", "yue"
    )

    fun getLanguageID(isoCode: String): Int {
        val baseCode = isoCode.lowercase().take(2)
        val index = languages.indexOf(baseCode)
        return if (index != -1) 50258 + index + 1 else 50259 // Default to English if not found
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

object OnnxKeys {
    val decoderKeys = (0 until 32).flatMap { i ->
        listOf(
            "past_key_values.$i.decoder.key",
            "past_key_values.$i.decoder.value",
            "past_key_values.$i.encoder.key",
            "past_key_values.$i.encoder.value",
            "present.$i.decoder.key",
            "present.$i.decoder.value",
            "present.$i.encoder.key",
            "present.$i.encoder.value"
        )
    }.associateWith { it }

    fun get(layer: Int, type: String, key: String): String {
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

    fun getIndexOfLargest(data: FloatArray, indexesToAvoid: List<Int> = emptyList()): Int {
        var max = -Float.MAX_VALUE
        var index = -1
        for (i in data.indices) {
            if (data[i] > max && !indexesToAvoid.contains(i)) {
                max = data[i]
                index = i
            }
        }
        return index
    }

    fun getIndexOfLargest(data: DoubleArray, indexesToAvoid: List<Int> = emptyList()): Int {
        var max = -Double.MAX_VALUE
        var index = -1
        for (i in data.indices) {
            if (data[i] > max && !indexesToAvoid.contains(i)) {
                max = data[i]
                index = i
            }
        }
        return index
    }

    fun logSumExpFast(data: FloatArray): Double {
        var max = -Float.MAX_VALUE
        for (v in data) if (v > max) max = v
        var sum = 0.0
        for (v in data) sum += Math.exp((v - max).toDouble())
        return max + Math.log(sum)
    }
}

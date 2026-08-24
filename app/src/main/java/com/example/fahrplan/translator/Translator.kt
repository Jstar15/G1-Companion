package com.example.fahrplan.translator

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxValue
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import android.content.Context
import android.icu.text.BreakIterator
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.util.Locale
import java.util.Optional

class Translator(
    private val context: Context,
    private val mode: Int,
    private val initListener: InitListener
) {
    interface InitListener {
        fun onInitializationFinished()
        fun onError(reasons: IntArray, value: Long)
    }

    interface TranslateListener {
        fun onTranslatedText(textToTranslate: String, translatedText: String, isFinal: Boolean)
        fun onFailure(reasons: IntArray, value: Long)
    }

    private var tokenizer: Tokenizer? = null
    private var onnxEnv: OrtEnvironment? = null
    private var encoderSession: OrtSession? = null
    private var decoderSession: OrtSession? = null
    private var cacheInitSession: OrtSession? = null
    private var embedAndLmHeadSession: OrtSession? = null
    
    private val mainHandler = Handler(Looper.getMainLooper())

    init {
        val t = Thread {
            try {
                Log.d("Translator", "Initializing ONNX Environment")
                onnxEnv = OrtEnvironment.getEnvironment()
                val filesDir = context.filesDir.path
                
                val encoderPath = "$filesDir/NLLB_encoder.onnx"
                val decoderPath = "$filesDir/NLLB_decoder.onnx"
                val vocabPath = "$filesDir/sentencepiece_bpe.model"
                val embedAndLmHeadPath = "$filesDir/NLLB_embed_and_lm_head.onnx"
                val cacheInitializerPath = "$filesDir/NLLB_cache_initializer.onnx"

                // Copy vocab file from assets if it doesn't exist in internal storage
                val vocabFile = File(vocabPath)
                if (!vocabFile.exists()) {
                    Log.d("Translator", "Copying vocab file from assets to internal storage")
                    try {
                        context.assets.open("sentencepiece_bpe.model").use { inputStream ->
                            vocabFile.outputStream().use { outputStream ->
                                inputStream.copyTo(outputStream)
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("Translator", "Failed to copy vocab file from assets", e)
                        mainHandler.post { initListener.onError(intArrayOf(ErrorCodes.ERROR_LOADING_MODEL), 1) }
                        return@Thread
                    }
                }

                // Check if other files exist
                val requiredFiles = listOf(encoderPath, decoderPath, embedAndLmHeadPath, cacheInitializerPath)
                val missingFiles = requiredFiles.filter { !File(it).exists() }
                if (missingFiles.isNotEmpty()) {
                    Log.e("Translator", "Missing model files: $missingFiles")
                    mainHandler.post { initListener.onError(intArrayOf(ErrorCodes.ERROR_LOADING_MODEL), missingFiles.size.toLong()) }
                    return@Thread
                }

                val opt = OrtSession.SessionOptions().apply {
                    setMemoryPatternOptimization(false)
                    setCPUArenaAllocator(false)
                    setIntraOpNumThreads(4) // Use multi-threading
                    setInterOpNumThreads(4)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    try {
                        addNnapi() // Hardware Acceleration
                    } catch (e: Exception) {
                        Log.w("Translator", "NNAPI not available, falling back to CPU")
                    }
                }

                Log.d("Translator", "Creating ONNX Sessions")
                decoderSession = onnxEnv?.createSession(decoderPath, opt)
                encoderSession = onnxEnv?.createSession(encoderPath, opt)
                cacheInitSession = onnxEnv?.createSession(cacheInitializerPath, opt)
                embedAndLmHeadSession = onnxEnv?.createSession(embedAndLmHeadPath, opt)

                Log.d("Translator", "Initializing Tokenizer")
                tokenizer = Tokenizer(vocabPath, if (mode == MADLAD_CACHE) Tokenizer.MADLAD else Tokenizer.NLLB)

                Log.d("Translator", "Initialization finished successfully")
                mainHandler.post { initListener.onInitializationFinished() }
            } catch (e: Exception) {
                Log.e("Translator", "Error during initialization", e)
                mainHandler.post { initListener.onError(intArrayOf(ErrorCodes.ERROR_LOADING_MODEL), 0) }
            }
        }
        t.start()
    }

    fun translate(
        textToTranslate: String,
        inputLanguage: CustomLocale,
        outputLanguage: CustomLocale,
        listener: TranslateListener
    ) {
        Thread {
            performTextTranslation(textToTranslate, inputLanguage, outputLanguage, listener)
        }.start()
    }

    private fun performTextTranslation(
        textToTranslate: String,
        inputLanguage: CustomLocale,
        outputLanguage: CustomLocale,
        listener: TranslateListener
    ) {
        val tokenizer = this.tokenizer ?: return

        // Simple sentence splitting
        val textSplit = mutableListOf<String>()
        val iterator = BreakIterator.getSentenceInstance(inputLanguage.locale)
        iterator.setText(textToTranslate)
        var start = iterator.first()
        var end = iterator.next()
        while (end != BreakIterator.DONE) {
            textSplit.add(textToTranslate.substring(start, end))
            start = end
            end = iterator.next()
        }

        var joinedResult = ""
        for (subtext in textSplit) {
            val correctedSubtext = correctText(subtext, inputLanguage.locale)
            val input = tokenizer.tokenize(inputLanguage.code, outputLanguage.code, correctedSubtext)

            try {
                val encoderResult = executeEncoder(input.inputIDs, input.attentionMask) ?: throw Exception("Encoder failed")
                
                val outputIds = mutableListOf<Int>()
                outputIds.add(2) // Initial bos_token for NLLB

                executeCacheDecoderGreedy(textToTranslate, input, encoderResult, outputIds, outputLanguage, joinedResult, object : TranslateListener {
                    override fun onTranslatedText(textToTranslate: String, translatedText: String, isFinal: Boolean) {
                        mainHandler.post { listener.onTranslatedText(textToTranslate, translatedText, false) }
                    }
                    override fun onFailure(reasons: IntArray, value: Long) {
                        mainHandler.post { listener.onFailure(reasons, value) }
                    }
                })

                val finalSplitResult = tokenizer.decode(outputIds.toIntArray())
                joinedResult += if (joinedResult.isEmpty()) finalSplitResult else " $finalSplitResult"
                encoderResult.close()
            } catch (e: Exception) {
                Log.e("Translator", "Translation error", e)
                mainHandler.post { listener.onFailure(intArrayOf(ErrorCodes.ERROR_EXECUTING_MODEL), 0) }
                return
            }
        }
        mainHandler.post { listener.onTranslatedText(textToTranslate, joinedResult, true) }
    }

    private fun executeEncoder(inputIDs: IntArray, attentionMask: IntArray): OnnxTensor? {
        val env = onnxEnv ?: return null
        val session = encoderSession ?: return null
        
        return try {
            val inputIDsTensor = TensorUtils.convertIntArrayToTensor(env, inputIDs)
            val attentionMaskTensor = TensorUtils.convertIntArrayToTensor(env, attentionMask)
            
            // For NLLB_CACHE mode as in RTranslator
            val embedInput = mutableMapOf<String, OnnxTensor>()
            embedInput["input_ids"] = inputIDsTensor
            embedInput["pre_logits"] = TensorUtils.createFloatTensorWithSingleValue(env, 0f, longArrayOf(1, 1, 1024))
            embedInput["use_lm_head"] = TensorUtils.convertBooleanToTensor(env, false)
            
            val embedResult = embedAndLmHeadSession?.run(embedInput, setOf("embed_matrix"))
            val embedMatrix = embedResult?.get("embed_matrix")?.get() as OnnxTensor

            val encoderInput = mutableMapOf<String, OnnxTensor>()
            encoderInput["input_ids"] = inputIDsTensor
            encoderInput["attention_mask"] = attentionMaskTensor
            encoderInput["embed_matrix"] = embedMatrix
            
            val result = session.run(encoderInput)
            embedResult?.close()
            result.get("last_hidden_state").get() as OnnxTensor
        } catch (e: OrtException) {
            Log.e("Translator", "Encoder error", e)
            null
        }
    }

    private fun executeCacheDecoderGreedy(
        textToTranslate: String,
        input: TokenizerResult,
        encoderResult: OnnxTensor,
        completeOutput: MutableList<Int>,
        outputLanguage: CustomLocale,
        joinedResult: String,
        listener: TranslateListener
    ) {
        val env = onnxEnv ?: return
        val session = decoderSession ?: return
        val tokenizer = this.tokenizer ?: return

        val eos = tokenizer.PieceToID("</s>")
        val nLayers = 12
        val hiddenSize = 64

        var inputIds = intArrayOf(2)
        var inputIDsTensor = TensorUtils.convertIntArrayToTensor(env, inputIds)
        val encoderAttentionMaskTensor = TensorUtils.convertIntArrayToTensor(env, input.attentionMask)

        val initInput = mutableMapOf<String, OnnxTensor>()
        initInput["encoder_hidden_states"] = encoderResult
        val initResult = cacheInitSession?.run(initInput) ?: return

        var result: OrtSession.Result? = null
        val emptyPreLogits = TensorUtils.createFloatTensorWithSingleValue(env, 0f, longArrayOf(1, 1, 1024))
        val emptyInputIds = TensorUtils.createInt64TensorWithSingleValue(env, 0, longArrayOf(1, 2))

        var max = -1
        var j = 1
        while (max != eos && j < 100) { // Safety break at 100 tokens
            val decoderInput = mutableMapOf<String, OnnxTensor>()
            decoderInput["input_ids"] = inputIDsTensor
            decoderInput["encoder_attention_mask"] = encoderAttentionMaskTensor

            val embedInput = mutableMapOf<String, OnnxTensor>()
            embedInput["input_ids"] = inputIDsTensor
            embedInput["pre_logits"] = emptyPreLogits
            embedInput["use_lm_head"] = TensorUtils.convertBooleanToTensor(env, false)
            val embedResult = embedAndLmHeadSession?.run(embedInput, setOf("embed_matrix"))
            decoderInput["embed_matrix"] = embedResult?.get("embed_matrix")?.get() as OnnxTensor

            if (j == 1) {
                val shape = longArrayOf(1, 16, 0, hiddenSize.toLong())
                val decoderPastTensor = OnnxTensor.createTensor(env, java.nio.FloatBuffer.wrap(FloatArray(0)), shape)
                for (i in 0 until nLayers) {
                    decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.key")] = decoderPastTensor
                    decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.value")] = decoderPastTensor
                    decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.key")] = initResult.get(OnnxKeys.getKey(i, "present", "encoder.key")).get() as OnnxTensor
                    decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.value")] = initResult.get(OnnxKeys.getKey(i, "present", "encoder.value")).get() as OnnxTensor
                }
            } else {
                for (i in 0 until nLayers) {
                    decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.key")] = result?.get(OnnxKeys.getKey(i, "present", "decoder.key"))?.get() as OnnxTensor
                    decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.value")] = result?.get(OnnxKeys.getKey(i, "present", "decoder.value"))?.get() as OnnxTensor
                    decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.key")] = initResult.get(OnnxKeys.getKey(i, "present", "encoder.key")).get() as OnnxTensor
                    decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.value")] = initResult.get(OnnxKeys.getKey(i, "present", "encoder.value")).get() as OnnxTensor
                }
            }

            val oldResult = result
            result = session.run(decoderInput)
            oldResult?.close()
            embedResult?.close()

            val lmHeadInput = mutableMapOf<String, OnnxTensor>()
            lmHeadInput["input_ids"] = emptyInputIds
            lmHeadInput["pre_logits"] = result.get("pre_logits").get() as OnnxTensor
            lmHeadInput["use_lm_head"] = TensorUtils.convertBooleanToTensor(env, true)
            val lmHeadResult = embedAndLmHeadSession?.run(lmHeadInput, setOf("logits"))
            val logits = lmHeadResult?.get("logits")?.get() as OnnxTensor
            
            val logitsBuffer = logits.floatBuffer
            max = Utils.findMaxIndex(logitsBuffer)
            completeOutput.add(max)
            lmHeadResult.close()

            if (j == 1 && mode == NLLB_CACHE) {
                inputIds[0] = tokenizer.getLanguageID(outputLanguage.code)
            } else {
                inputIds[0] = max
            }
            inputIDsTensor = TensorUtils.convertIntArrayToTensor(env, inputIds)
            
            val partialResult = tokenizer.decode(completeOutput.toIntArray())
            mainHandler.post { listener.onTranslatedText(textToTranslate, joinedResult + partialResult, false) }
            j++
        }
        result?.close()
        initResult.close()
    }

    private fun correctText(text: String, locale: Locale): String {
        if (locale.language == "th") return text
        var corrected = text.trim()
        if (corrected.length >= 2) {
            if (!Character.isLetterOrDigit(corrected[corrected.length - 1])) {
                return corrected
            }
            return corrected + getSentenceTerminator(locale)
        }
        return text
    }

    private fun getSentenceTerminator(locale: Locale): String {
        return when (locale.language) {
            "zh", "ja", "ko" -> "。"
            "hi" -> "।"
            "my" -> "။"
            else -> "."
        }
    }

    companion object {
        const val NLLB_CACHE = 6
        const val MADLAD_CACHE = 5
    }
}

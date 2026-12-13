package com.jstar.g1companion.translator

import ai.onnxruntime.OnnxTensor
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
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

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

    /**
     * All NLLB work runs on one thread. The old code spawned a raw `Thread` per call, so two
     * translations could drive the same four OrtSessions at once and interleave their KV caches.
     */
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "nllb-translator")
    }

    @Volatile
    private var isClosed = false

    init {
        executor.execute { initialize() }
    }

    private fun initialize() {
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
                    return
                }
            }

            // Check if other files exist
            val requiredFiles = listOf(encoderPath, decoderPath, embedAndLmHeadPath, cacheInitializerPath)
            val missingFiles = requiredFiles.filter { !File(it).exists() }
            if (missingFiles.isNotEmpty()) {
                Log.e("Translator", "Missing model files: $missingFiles")
                mainHandler.post { initListener.onError(intArrayOf(ErrorCodes.ERROR_LOADING_MODEL), missingFiles.size.toLong()) }
                return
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

    fun translate(
        textToTranslate: String,
        inputLanguage: CustomLocale,
        outputLanguage: CustomLocale,
        listener: TranslateListener
    ) {
        if (isClosed) return
        try {
            executor.execute {
                performTextTranslation(textToTranslate, inputLanguage, outputLanguage, listener)
            }
        } catch (e: RejectedExecutionException) {
            Log.w("Translator", "translate() ignored after close()")
        }
    }

    /**
     * Releases all four ONNX sessions (hundreds of MB) and the tokenizer's native processor.
     * Queued on the translator thread so no in-flight decode can still be using them.
     */
    fun close() {
        if (isClosed) return
        isClosed = true
        try {
            executor.execute { releaseSessions() }
        } catch (e: RejectedExecutionException) {
            releaseSessions()
        }
        executor.shutdown()
    }

    private fun releaseSessions() {
        runCatching { encoderSession?.close() }
        encoderSession = null
        runCatching { decoderSession?.close() }
        decoderSession = null
        runCatching { cacheInitSession?.close() }
        cacheInitSession = null
        runCatching { embedAndLmHeadSession?.close() }
        embedAndLmHeadSession = null
        runCatching { tokenizer?.close() }
        tokenizer = null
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

            var encoderResult: EncoderOutput? = null
            try {
                encoderResult = executeEncoder(input.inputIDs, input.attentionMask)
                    ?: throw Exception("Encoder failed")

                val outputIds = mutableListOf<Int>()
                outputIds.add(2) // Initial bos_token for NLLB

                executeCacheDecoderGreedy(
                    textToTranslate,
                    input,
                    encoderResult.hiddenState,
                    outputIds,
                    outputLanguage,
                    joinedResult,
                    object : TranslateListener {
                        override fun onTranslatedText(textToTranslate: String, translatedText: String, isFinal: Boolean) {
                            mainHandler.post { listener.onTranslatedText(textToTranslate, translatedText, false) }
                        }

                        override fun onFailure(reasons: IntArray, value: Long) {
                            mainHandler.post { listener.onFailure(reasons, value) }
                        }
                    }
                )

                val finalSplitResult = tokenizer.decode(outputIds.toIntArray())
                joinedResult += if (joinedResult.isEmpty()) finalSplitResult else " $finalSplitResult"
            } catch (e: Exception) {
                Log.e("Translator", "Translation error", e)
                mainHandler.post { listener.onFailure(intArrayOf(ErrorCodes.ERROR_EXECUTING_MODEL), 0) }
                return
            } finally {
                runCatching { encoderResult?.close() }
            }
        }
        mainHandler.post { listener.onTranslatedText(textToTranslate, joinedResult, true) }
    }

    /**
     * Owns the encoder run result, which keeps the returned `last_hidden_state` tensor alive.
     * ONNX Runtime frees an output tensor when its [OrtSession.Result] is closed, so the result has
     * to travel with the tensor instead of being closed inside `executeEncoder`.
     */
    private class EncoderOutput(
        private val result: OrtSession.Result?,
        val hiddenState: OnnxTensor
    ) : AutoCloseable {
        override fun close() {
            runCatching { result?.close() }
        }
    }

    private fun executeEncoder(inputIDs: IntArray, attentionMask: IntArray): EncoderOutput? {
        val env = onnxEnv ?: return null
        val session = encoderSession ?: return null

        var inputIDsTensor: OnnxTensor? = null
        var attentionMaskTensor: OnnxTensor? = null
        var preLogitsTensor: OnnxTensor? = null
        var useLmHeadTensor: OnnxTensor? = null
        var embedResult: OrtSession.Result? = null
        var result: OrtSession.Result? = null
        try {
            inputIDsTensor = TensorUtils.convertIntArrayToTensor(env, inputIDs)
            attentionMaskTensor = TensorUtils.convertIntArrayToTensor(env, attentionMask)
            preLogitsTensor = TensorUtils.createFloatTensorWithSingleValue(env, 0f, longArrayOf(1, 1, 1024))
            useLmHeadTensor = TensorUtils.convertBooleanToTensor(env, false)

            // For NLLB_CACHE mode as in RTranslator
            val embedInput = mutableMapOf<String, OnnxTensor>()
            embedInput["input_ids"] = inputIDsTensor
            embedInput["pre_logits"] = preLogitsTensor
            embedInput["use_lm_head"] = useLmHeadTensor

            embedResult = embedAndLmHeadSession?.run(embedInput, setOf("embed_matrix"))
            val embedMatrix = embedResult?.get("embed_matrix")?.get() as OnnxTensor

            val encoderInput = mutableMapOf<String, OnnxTensor>()
            encoderInput["input_ids"] = inputIDsTensor
            encoderInput["attention_mask"] = attentionMaskTensor
            encoderInput["embed_matrix"] = embedMatrix

            result = session.run(encoderInput)
            val lastHiddenState = result.get("last_hidden_state").get() as OnnxTensor
            val output = EncoderOutput(result, lastHiddenState)
            result = null // ownership transferred
            return output
        } catch (e: OrtException) {
            Log.e("Translator", "Encoder error", e)
            return null
        } finally {
            runCatching { result?.close() }
            runCatching { embedResult?.close() }
            runCatching { inputIDsTensor?.close() }
            runCatching { attentionMaskTensor?.close() }
            runCatching { preLogitsTensor?.close() }
            runCatching { useLmHeadTensor?.close() }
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

        // NLLB conditions the decoder on the prompt [decoder_start_token_id = </s> = 2, tgt_lang_id,
        // ...]. The old code seeded the language id as the very first token, which skipped the start
        // token, shifted the prompt by one position and corrupted the first generated token.
        val languageId = tokenizer.getLanguageID(outputLanguage.code)
        if (mode == NLLB_CACHE && languageId < 0) {
            Log.w("Translator", "Unknown output language ${outputLanguage.code}; falling back to BOS")
        }
        val seedToken = NllbDecoderPrompt.inputToken(
            step = 1,
            mode = mode,
            languageId = languageId,
            previousToken = NllbDecoderPrompt.DECODER_START_TOKEN
        )

        var inputIds = intArrayOf(seedToken)
        var inputIDsTensor: OnnxTensor? = TensorUtils.convertIntArrayToTensor(env, inputIds)
        var encoderAttentionMaskTensor: OnnxTensor? = TensorUtils.convertIntArrayToTensor(env, input.attentionMask)

        val initInput = mutableMapOf<String, OnnxTensor>()
        initInput["encoder_hidden_states"] = encoderResult
        var initResult: OrtSession.Result? = null
        var result: OrtSession.Result? = null
        var emptyPreLogits: OnnxTensor? = null
        var emptyInputIds: OnnxTensor? = null
        var decoderPastTensor: OnnxTensor? = null

        try {
            initResult = cacheInitSession?.run(initInput) ?: return
            emptyPreLogits = TensorUtils.createFloatTensorWithSingleValue(env, 0f, longArrayOf(1, 1, 1024))
            emptyInputIds = TensorUtils.createInt64TensorWithSingleValue(env, 0, longArrayOf(1, 2))

            var max = -1
            var j = 1
            while (max != eos && j < 100) { // Safety break at 100 tokens
                val decoderInput = mutableMapOf<String, OnnxTensor>()
                decoderInput["input_ids"] = inputIDsTensor!!
                decoderInput["encoder_attention_mask"] = encoderAttentionMaskTensor!!

                var embedResult: OrtSession.Result? = null
                var useLmHeadFalse: OnnxTensor? = null
                var lmHeadResult: OrtSession.Result? = null
                var lmHeadUseLmHead: OnnxTensor? = null
                try {
                    val embedInput = mutableMapOf<String, OnnxTensor>()
                    embedInput["input_ids"] = inputIDsTensor!!
                    embedInput["pre_logits"] = emptyPreLogits!!
                    useLmHeadFalse = TensorUtils.convertBooleanToTensor(env, false)
                    embedInput["use_lm_head"] = useLmHeadFalse
                    embedResult = embedAndLmHeadSession?.run(embedInput, setOf("embed_matrix"))
                    decoderInput["embed_matrix"] = embedResult?.get("embed_matrix")?.get() as OnnxTensor

                    if (j == 1) {
                        val shape = longArrayOf(1, 16, 0, hiddenSize.toLong())
                        decoderPastTensor = OnnxTensor.createTensor(
                            env,
                            java.nio.FloatBuffer.wrap(FloatArray(0)),
                            shape
                        )
                        for (i in 0 until nLayers) {
                            decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.key")] = decoderPastTensor
                            decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.value")] = decoderPastTensor
                            decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.key")] =
                                initResult!!.get(OnnxKeys.getKey(i, "present", "encoder.key")).get() as OnnxTensor
                            decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.value")] =
                                initResult!!.get(OnnxKeys.getKey(i, "present", "encoder.value")).get() as OnnxTensor
                        }
                    } else {
                        for (i in 0 until nLayers) {
                            decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.key")] =
                                result!!.get(OnnxKeys.getKey(i, "present", "decoder.key")).get() as OnnxTensor
                            decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.value")] =
                                result!!.get(OnnxKeys.getKey(i, "present", "decoder.value")).get() as OnnxTensor
                            decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.key")] =
                                initResult!!.get(OnnxKeys.getKey(i, "present", "encoder.key")).get() as OnnxTensor
                            decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.value")] =
                                initResult!!.get(OnnxKeys.getKey(i, "present", "encoder.value")).get() as OnnxTensor
                        }
                    }

                    val oldResult = result
                    result = session.run(decoderInput)
                    runCatching { oldResult?.close() }
                    runCatching { embedResult?.close() }
                    embedResult = null

                    val lmHeadInput = mutableMapOf<String, OnnxTensor>()
                    lmHeadInput["input_ids"] = emptyInputIds!!
                    lmHeadInput["pre_logits"] = result!!.get("pre_logits").get() as OnnxTensor
                    lmHeadUseLmHead = TensorUtils.convertBooleanToTensor(env, true)
                    lmHeadInput["use_lm_head"] = lmHeadUseLmHead
                    lmHeadResult = embedAndLmHeadSession?.run(lmHeadInput, setOf("logits"))
                    val logits = lmHeadResult?.get("logits")?.get() as OnnxTensor

                    val logitsBuffer = logits.floatBuffer
                    max = Utils.findMaxIndex(logitsBuffer)
                    // Step 1 only seeds KV-cache position 0 with the decoder start token; its
                    // prediction is the (overridden) language token and must not enter the output.
                    if (NllbDecoderPrompt.recordsOutput(j, mode, languageId)) {
                        completeOutput.add(max)
                    } else if (max == eos) {
                        // The bootstrap prediction can legitimately be `</s>`. Letting that satisfy
                        // `while (max != eos)` would end the decode after one step and return an
                        // empty translation, so the loop must not see it as a stop condition.
                        max = -1
                    }
                } finally {
                    runCatching { lmHeadResult?.close() }
                    runCatching { embedResult?.close() }
                    runCatching { lmHeadUseLmHead?.close() }
                    runCatching { useLmHeadFalse?.close() }
                }

                // Step 2 feeds the target language id; every later step feeds the last token.
                inputIds = intArrayOf(
                    NllbDecoderPrompt.inputToken(
                        step = j + 1,
                        mode = mode,
                        languageId = languageId,
                        previousToken = max
                    )
                )
                // Every step gets a fresh tensor; the previous one is released here instead of
                // leaking one OnnxTensor per generated token.
                val previousTensor = inputIDsTensor
                inputIDsTensor = TensorUtils.convertIntArrayToTensor(env, inputIds)
                runCatching { previousTensor?.close() }

                if (completeOutput.isNotEmpty()) {
                    val partialResult = tokenizer.decode(completeOutput.toIntArray())
                    mainHandler.post { listener.onTranslatedText(textToTranslate, joinedResult + partialResult, false) }
                }
                j++
            }
        } finally {
            runCatching { result?.close() }
            runCatching { initResult?.close() }
            runCatching { decoderPastTensor?.close() }
            runCatching { emptyPreLogits?.close() }
            runCatching { emptyInputIds?.close() }
            runCatching { inputIDsTensor?.close() }
            runCatching { encoderAttentionMaskTensor?.close() }
        }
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

package com.example.fahrplan.translator

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.extensions.OrtxPackage
import ai.onnxruntime.providers.NNAPIFlags // <-- NEEDED FOR TENSOR OPTIMIZATION
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import java.util.ArrayDeque
import java.util.EnumSet // <-- NEEDED FOR TENSOR OPTIMIZATION

enum class WhisperModelType {
    RTRANSLATOR_CUSTOM, // 12-layer split with cache initializer
    HUGGINGFACE_OPTIMUM // 4-layer standard Optimum export
}

class WhisperRecognizer(
    private val context: Context,
    private val modelType: WhisperModelType,
    private val modelName: String = "",
    private val initListener: InitListener
) {
    interface InitListener {
        fun onInitializationFinished()
        fun onError(reasons: IntArray, value: Long)
    }

    interface RecognizerListener {
        fun onSpeechRecognizedResult(text: String, languageCode: String, confidenceScore: Double, isFinal: Boolean)
        fun onError(reasons: IntArray, value: Long)
    }

    private var onnxEnv: OrtEnvironment = OrtEnvironment.getEnvironment()

    // Shared Sessions
    private var initSession: OrtSession? = null
    private var detokenizerSession: OrtSession? = null

    // RTranslator Model Sessions
    private var rTransEncoderSession: OrtSession? = null
    private var rTransCacheInitSession: OrtSession? = null
    private var rTransDecoderSession: OrtSession? = null

    // HuggingFace Model Sessions
    private var hfEncoderSession: OrtSession? = null
    private var hfDecoderSession: OrtSession? = null
    private var hfDecoderWithPastSession: OrtSession? = null
    private var hfRequiresEncoderHidden = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var isRecognizing = false
    private val dataToRecognize = ArrayDeque<DataContainer>()
    private val callbacks = mutableListOf<RecognizerListener>()

    private val START_TOKEN_ID = 50258
    private val TRANSCRIBE_TOKEN_ID = 50359
    private val NO_TIMESTAMPS_TOKEN_ID = 50363

    init {
        Thread {
            try {
                val filesDir = context.filesDir.path

                // Common options for standard pre/post processing
                val optBase = createSessionOptions(isHfOptimum = false)
                // Specific options tailored to the model architecture
                val optModel = createSessionOptions(isHfOptimum = (modelType == WhisperModelType.HUGGINGFACE_OPTIMUM))

                // 1. Initialize Common Pre/Post Processing
                initSession = onnxEnv.createSession("$filesDir/Whisper_initializer.onnx", optBase)
                detokenizerSession = onnxEnv.createSession("$filesDir/Whisper_detokenizer.onnx", optBase)

                // 2. Route to Specific Model Initializer
                when (modelType) {
                    WhisperModelType.RTRANSLATOR_CUSTOM -> initRTranslatorModel(filesDir, optModel)
                    WhisperModelType.HUGGINGFACE_OPTIMUM -> initHuggingFaceModel(filesDir, optModel)
                }

                mainHandler.post { initListener.onInitializationFinished() }
            } catch (e: Exception) {
                Log.e("WhisperRecognizer", "Initialization failed", e)
                mainHandler.post { initListener.onError(intArrayOf(ErrorCodes.ERROR_LOADING_MODEL), 0) }
            }
        }.start()
    }

    // Creates isolated SessionOptions to prevent graph fusion bugs in INT8 models
    private fun createSessionOptions(isHfOptimum: Boolean): OrtSession.SessionOptions {
        return OrtSession.SessionOptions().apply {
            registerCustomOpLibrary(OrtxPackage.getLibraryPath())
            setCPUArenaAllocator(false)
            setMemoryPatternOptimization(false)

            // This is the magic number for ARM CPU efficiency on dynamic INT8 models
            setIntraOpNumThreads(4)
            setInterOpNumThreads(4)

            if (isHfOptimum) {
                // 1. DO NOT addNnapi() here. Tensor TPU does not support dynamic quantization.
                // 2. Use BASIC_OPT to prevent fusing bugs.
                // The CPU's native XNNPACK will process the INT8 math incredibly fast.
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
            } else {
                // For your FP32 models, we CAN use the Tensor TPU safely!
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                try {
                    // TENSOR CHIP OPTIMIZATION:
                    // Force the TPU to use high-speed FP16 and prevent slow TPU-to-CPU ping-ponging
                    val nnapiFlags = EnumSet.of(NNAPIFlags.USE_FP16, NNAPIFlags.CPU_DISABLED)
                    addNnapi(nnapiFlags)
                } catch (e: Exception) {
                    Log.w("Whisper", "NNAPI not available", e)
                }
            }
        }
    }

    // =================================================================================
    // INITIALIZATION ROUTING
    // =================================================================================

    private fun initRTranslatorModel(filesDir: String, opt: OrtSession.SessionOptions) {
        rTransEncoderSession = onnxEnv.createSession("$filesDir/Whisper_encoder.onnx", opt)
        rTransCacheInitSession = onnxEnv.createSession("$filesDir/Whisper_cache_initializer.onnx", opt)
        rTransDecoderSession = onnxEnv.createSession("$filesDir/Whisper_decoder.onnx", opt)
    }

    private fun initHuggingFaceModel(filesDir: String, opt: OrtSession.SessionOptions) {
        val prefix = if (modelName.contains("Thai", ignoreCase = true)) "thai_" else ""
        hfEncoderSession = onnxEnv.createSession("$filesDir/${prefix}encoder_model_int8.onnx", opt)
        hfDecoderSession = onnxEnv.createSession("$filesDir/${prefix}decoder_model_int8.onnx", opt)
        hfDecoderWithPastSession = onnxEnv.createSession("$filesDir/${prefix}decoder_with_past_model_int8.onnx", opt)
        hfRequiresEncoderHidden = hfDecoderWithPastSession?.inputNames?.contains("encoder_hidden_states") == true
    }

    // =================================================================================
    // CORE PIPELINE
    // =================================================================================

    fun addCallback(callback: RecognizerListener) {
        synchronized(lock) { callbacks.add(callback) }
    }

    fun recognize(data: FloatArray, languageCode: String) {
        synchronized(lock) {
            dataToRecognize.addLast(DataContainer(data, languageCode))
            if (!isRecognizing) processNextRequest()
        }
    }

    private fun processNextRequest() {
        val request = synchronized(lock) {
            if (dataToRecognize.isEmpty()) { isRecognizing = false; return }
            isRecognizing = true
            dataToRecognize.pollFirst()
        } ?: return

        Thread {
            performRecognition(request)
            processNextRequest()
        }.start()
    }

    private fun performRecognition(request: DataContainer) {
        try {
            OnnxTensor.createTensor(
                onnxEnv,
                FloatBuffer.wrap(request.data),
                longArrayOf(1, request.data.size.toLong())
            ).use { audioTensor ->

                initSession?.run(mapOf("audio_pcm" to audioTensor))?.use { initOutputs ->
                    val inputFeatures = initOutputs.get(0) as OnnxTensor

                    val languageID = WhisperMapping.getLanguageID(request.languageCode)
                    val initialTokens = intArrayOf(START_TOKEN_ID, languageID, TRANSCRIBE_TOKEN_ID, NO_TIMESTAMPS_TOKEN_ID)

                    val completeOutput = when (modelType) {
                        WhisperModelType.RTRANSLATOR_CUSTOM -> decodeRTranslator(inputFeatures, initialTokens)
                        WhisperModelType.HUGGINGFACE_OPTIMUM -> decodeHuggingFace(inputFeatures, initialTokens)
                    }

                    if (completeOutput.isNotEmpty()) {
                        val sequences = completeOutput.toIntArray()
                        OnnxTensor.createTensor(
                            onnxEnv,
                            IntBuffer.wrap(sequences),
                            longArrayOf(1, 1, sequences.size.toLong())
                        ).use { seqTensor ->
                            detokenizerSession?.run(mapOf("sequences" to seqTensor))?.use { detokOutputs ->
                                val textResult = detokOutputs.get(0).value as Array<Array<String>>
                                val finalText = correctText(textResult[0][0])

                                mainHandler.post {
                                    synchronized(lock) {
                                        callbacks.forEach { it.onSpeechRecognizedResult(finalText, request.languageCode, 1.0, true) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("WhisperRecognizer", "Recognition error", e)
            mainHandler.post {
                synchronized(lock) {
                    callbacks.forEach { it.onError(intArrayOf(ErrorCodes.ERROR_EXECUTING_MODEL), 0) }
                }
            }
        }
    }

    // =================================================================================
    // DECODER ROUTE 1: RTranslator Custom Model (12 Layers)
    // =================================================================================

    private fun decodeRTranslator(inputFeatures: OnnxTensor, initialTokens: IntArray): List<Int> {
        val encoderOutputs = rTransEncoderSession?.run(mapOf("input_features" to inputFeatures)) ?: return emptyList()

        return encoderOutputs.use { encOutputs ->
            val encoderHiddenStates = encOutputs.get(0) as OnnxTensor
            val cacheInitResult = rTransCacheInitSession?.run(mapOf("encoder_hidden_states" to encoderHiddenStates)) ?: return emptyList()

            cacheInitResult.use { cacheRes ->
                val completeOutput = mutableListOf<Int>()
                var currentMax = -1
                var j = 1
                var decoderResult: OrtSession.Result? = null
                var emptyPastTensor: OnnxTensor? = null
                val numLayers = 12

                try {
                    while ((j <= 4 || currentMax != 50257) && j < 100) {
                        val token = if (j <= 4) initialTokens[j - 1] else currentMax
                        val inputIDsTensor = TensorUtils.convertIntArrayToTensor(onnxEnv, intArrayOf(token))
                        val decoderInput = mutableMapOf<String, OnnxTensor>("input_ids" to inputIDsTensor)
                        val extraTensors = mutableListOf<OnnxTensor>()

                        // Add cache_position and attention_mask if required by the model
                        if (rTransDecoderSession?.inputNames?.contains("cache_position") == true) {
                            val cp = TensorUtils.createInt64TensorWithSingleValue(onnxEnv, (j - 1).toLong(), longArrayOf(1))
                            decoderInput["cache_position"] = cp
                            extraTensors.add(cp)
                        }
                        if (rTransDecoderSession?.inputNames?.contains("attention_mask") == true) {
                            val amData = LongArray(j) { 1L }
                            val am = OnnxTensor.createTensor(onnxEnv, LongBuffer.wrap(amData), longArrayOf(1, j.toLong()))
                            decoderInput["attention_mask"] = am
                            extraTensors.add(am)
                        }

                        if (j == 1) {
                            emptyPastTensor = OnnxTensor.createTensor(onnxEnv, FloatBuffer.wrap(FloatArray(0)), longArrayOf(1, numLayers.toLong(), 0, 64))
                            for (i in 0 until numLayers) {
                                decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.key")] = emptyPastTensor!!
                                decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.value")] = emptyPastTensor!!
                                decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.key")] = cacheRes.get(OnnxKeys.getKey(i, "present", "encoder.key")).get() as OnnxTensor
                                decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.value")] = cacheRes.get(OnnxKeys.getKey(i, "present", "encoder.value")).get() as OnnxTensor
                            }
                        } else {
                            for (i in 0 until numLayers) {
                                decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.key")] = decoderResult?.get(OnnxKeys.getKey(i, "present", "decoder.key"))?.get() as OnnxTensor
                                decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.value")] = decoderResult?.get(OnnxKeys.getKey(i, "present", "decoder.value"))?.get() as OnnxTensor
                                decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.key")] = cacheRes.get(OnnxKeys.getKey(i, "present", "encoder.key")).get() as OnnxTensor
                                decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.value")] = cacheRes.get(OnnxKeys.getKey(i, "present", "encoder.value")).get() as OnnxTensor
                            }
                        }

                        val oldResult = decoderResult
                        decoderResult = rTransDecoderSession?.run(decoderInput)
                        oldResult?.close()
                        inputIDsTensor.close()
                        extraTensors.forEach { it.close() }

                        val logits = decoderResult?.get("logits")?.get() as OnnxTensor
                        currentMax = Utils.findMaxIndex(logits.floatBuffer)
                        completeOutput.add(currentMax)
                        j++
                    }
                } finally {
                    decoderResult?.close()
                    emptyPastTensor?.close()
                }
                completeOutput
            }
        }
    }

    // =================================================================================
    // DECODER ROUTE 2: Hugging Face Optimum Model (4 Layers)
    // =================================================================================

    private fun decodeHuggingFace(inputFeatures: OnnxTensor, initialTokens: IntArray): List<Int> {
        val encoderOutputs = hfEncoderSession?.run(mapOf("input_features" to inputFeatures)) ?: return emptyList()

        return encoderOutputs.use { encOutputs ->
            val encoderHiddenStates = encOutputs.get(0) as OnnxTensor
            val completeOutput = mutableListOf<Int>()
            var currentMax = -1
            var j = 1
            var decoderResult: OrtSession.Result? = null
            var initialStepResult: OrtSession.Result? = null
            val numLayers = 4

            try {
                while ((j <= 4 || currentMax != 50257) && j < 100) {
                    val token = if (j <= 4) initialTokens[j - 1] else currentMax
                    val inputIDsTensor = TensorUtils.convertIntArrayToTensor(onnxEnv, intArrayOf(token))
                    val decoderInput = mutableMapOf<String, OnnxTensor>("input_ids" to inputIDsTensor)
                    val extraTensors = mutableListOf<OnnxTensor>()

                    if (j == 1) {
                        decoderInput["encoder_hidden_states"] = encoderHiddenStates
                        
                        // Add cache_position and attention_mask if required by the model
                        if (hfDecoderSession?.inputNames?.contains("cache_position") == true) {
                            val cp = TensorUtils.createInt64TensorWithSingleValue(onnxEnv, 0L, longArrayOf(1))
                            decoderInput["cache_position"] = cp
                            extraTensors.add(cp)
                        }
                        if (hfDecoderSession?.inputNames?.contains("attention_mask") == true) {
                            val am = TensorUtils.createInt64TensorWithSingleValue(onnxEnv, 1L, longArrayOf(1, 1))
                            decoderInput["attention_mask"] = am
                            extraTensors.add(am)
                        }
                        
                        decoderResult = hfDecoderSession?.run(decoderInput)
                        initialStepResult = decoderResult
                    } else {
                        if (hfRequiresEncoderHidden) decoderInput["encoder_hidden_states"] = encoderHiddenStates

                        // Add cache_position and attention_mask for KV cache steps
                        if (hfDecoderWithPastSession?.inputNames?.contains("cache_position") == true) {
                            val cp = TensorUtils.createInt64TensorWithSingleValue(onnxEnv, (j - 1).toLong(), longArrayOf(1))
                            decoderInput["cache_position"] = cp
                            extraTensors.add(cp)
                        }
                        if (hfDecoderWithPastSession?.inputNames?.contains("attention_mask") == true) {
                            val amData = LongArray(j) { 1L }
                            val am = OnnxTensor.createTensor(onnxEnv, LongBuffer.wrap(amData), longArrayOf(1, j.toLong()))
                            decoderInput["attention_mask"] = am
                            extraTensors.add(am)
                        }

                        for (i in 0 until numLayers) {
                            decoderInput["past_key_values.$i.decoder.key"] = decoderResult?.get("present.$i.decoder.key")?.get() as OnnxTensor
                            decoderInput["past_key_values.$i.decoder.value"] = decoderResult?.get("present.$i.decoder.value")?.get() as OnnxTensor
                            decoderInput["past_key_values.$i.encoder.key"] = initialStepResult?.get("present.$i.encoder.key")?.get() as OnnxTensor
                            decoderInput["past_key_values.$i.encoder.value"] = initialStepResult?.get("present.$i.encoder.value")?.get() as OnnxTensor
                        }

                        val oldResult = decoderResult
                        decoderResult = hfDecoderWithPastSession?.run(decoderInput)
                        if (oldResult != initialStepResult) oldResult?.close()
                    }

                    inputIDsTensor.close()
                    extraTensors.forEach { it.close() }
                    val logits = decoderResult?.get("logits")?.get() as OnnxTensor
                    currentMax = Utils.findMaxIndex(logits.floatBuffer)
                    completeOutput.add(currentMax)
                    j++
                }
            } finally {
                if (decoderResult != initialStepResult) decoderResult?.close()
                initialStepResult?.close()
            }
            completeOutput
        }
    }

    private fun correctText(text: String): String = text.replace(Regex("<\\|[^>]*\\|> ?"), "").trim().replaceFirstChar { it.uppercase() }

    private data class DataContainer(val data: FloatArray, val languageCode: String)
}
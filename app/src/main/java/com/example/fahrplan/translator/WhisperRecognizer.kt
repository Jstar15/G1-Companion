package com.example.fahrplan.translator

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import ai.onnxruntime.extensions.OrtxPackage
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.util.ArrayDeque

class WhisperRecognizer(
    private val context: Context,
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
    private var initSession: OrtSession? = null
    private var encoderSession: OrtSession? = null
    private var cacheInitSession: OrtSession? = null
    private var decoderSession: OrtSession? = null
    private var detokenizerSession: OrtSession? = null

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
                val modelInitPath = "$filesDir/Whisper_initializer.onnx"
                val encoderPath = "$filesDir/Whisper_encoder.onnx"
                val decoderPath = "$filesDir/Whisper_decoder.onnx"
                val cacheInitPath = "$filesDir/Whisper_cache_initializer.onnx"
                val detokenizerPath = "$filesDir/Whisper_detokenizer.onnx"

                val requiredFiles = listOf(modelInitPath, encoderPath, decoderPath, cacheInitPath, detokenizerPath)
                val missingFiles = requiredFiles.filter { !File(it).exists() }
                if (missingFiles.isNotEmpty()) {
                    Log.e("WhisperRecognizer", "Missing model files: $missingFiles")
                    mainHandler.post { initListener.onError(intArrayOf(ErrorCodes.ERROR_LOADING_MODEL), missingFiles.size.toLong()) }
                    return@Thread
                }

                val opt = OrtSession.SessionOptions().apply {
                    registerCustomOpLibrary(OrtxPackage.getLibraryPath())
                    setCPUArenaAllocator(false)
                    setMemoryPatternOptimization(false)
                    setIntraOpNumThreads(4) // Use multi-threading
                    setInterOpNumThreads(4)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    try {
                        addNnapi() // Hardware Acceleration
                    } catch (e: Exception) {
                        Log.w("WhisperRecognizer", "NNAPI not available, falling back to CPU")
                    }
                }

                initSession = onnxEnv.createSession(modelInitPath, opt)
                encoderSession = onnxEnv.createSession(encoderPath, opt)
                cacheInitSession = onnxEnv.createSession(cacheInitPath, opt)
                decoderSession = onnxEnv.createSession(decoderPath, opt)
                detokenizerSession = onnxEnv.createSession(detokenizerPath, opt)

                mainHandler.post { initListener.onInitializationFinished() }
            } catch (e: Exception) {
                Log.e("WhisperRecognizer", "Initialization failed", e)
                mainHandler.post { initListener.onError(intArrayOf(ErrorCodes.ERROR_LOADING_MODEL), 0) }
            }
        }.start()
    }

    fun addCallback(callback: RecognizerListener) {
        synchronized(lock) { callbacks.add(callback) }
    }

    fun recognize(data: FloatArray, languageCode: String) {
        synchronized(lock) {
            dataToRecognize.addLast(DataContainer(data, languageCode))
            if (!isRecognizing) {
                processNextRequest()
            }
        }
    }

    private fun processNextRequest() {
        val request = synchronized(lock) {
            if (dataToRecognize.isEmpty()) {
                isRecognizing = false
                return
            }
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
            val env = onnxEnv
            val audioTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(request.data), longArrayOf(1, request.data.size.toLong()))

            // Pre-ops
            val initInputs = mapOf("audio_pcm" to audioTensor)
            val initOutputs = initSession?.run(initInputs) ?: return
            val inputFeatures = initOutputs.get(0) as OnnxTensor

            // Encoder
            val encoderInputs = mapOf("input_features" to inputFeatures)
            val encoderOutputs = encoderSession?.run(encoderInputs) ?: return
            val encoderHiddenStates = encoderOutputs.get(0) as OnnxTensor

            // Cache Initializer
            val cacheInitInputs = mapOf("encoder_hidden_states" to encoderHiddenStates)
            val cacheInitResult = cacheInitSession?.run(cacheInitInputs) ?: return

            // Decoder loop
            val startTime = System.currentTimeMillis()
            val eos = 50257
            val completeOutput = mutableListOf<Int>()
            val languageID = WhisperMapping.getLanguageID(request.languageCode)
            val initialTokens = intArrayOf(START_TOKEN_ID, languageID, TRANSCRIBE_TOKEN_ID, NO_TIMESTAMPS_TOKEN_ID)

            var currentMax = -1
            var j = 1
            var decoderResult: OrtSession.Result? = null

            while (currentMax != eos && j < 100) { // Reduced from 200 for live speed
                val token = if (j <= 4) initialTokens[j - 1] else currentMax
                val inputIDsTensor = TensorUtils.convertIntArrayToTensor(env, intArrayOf(token))

                val decoderInput = mutableMapOf<String, OnnxTensor>()
                decoderInput["input_ids"] = inputIDsTensor

                if (j == 1) {
                    val shape = longArrayOf(1, 12, 0, 64)
                    val decoderPastTensor = OnnxTensor.createTensor(env, java.nio.FloatBuffer.wrap(FloatArray(0)), shape)
                    for (i in 0 until 12) {
                        decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.key")] = decoderPastTensor
                        decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.value")] = decoderPastTensor
                        decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.key")] = cacheInitResult.get(OnnxKeys.getKey(i, "present", "encoder.key")).get() as OnnxTensor
                        decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.value")] = cacheInitResult.get(OnnxKeys.getKey(i, "present", "encoder.value")).get() as OnnxTensor
                    }
                } else {
                    for (i in 0 until 12) {
                        decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.key")] = decoderResult?.get(OnnxKeys.getKey(i, "present", "decoder.key"))?.get() as OnnxTensor
                        decoderInput[OnnxKeys.getKey(i, "past_key_values", "decoder.value")] = decoderResult?.get(OnnxKeys.getKey(i, "present", "decoder.value"))?.get() as OnnxTensor
                        decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.key")] = cacheInitResult.get(OnnxKeys.getKey(i, "present", "encoder.key")).get() as OnnxTensor
                        decoderInput[OnnxKeys.getKey(i, "past_key_values", "encoder.value")] = cacheInitResult.get(OnnxKeys.getKey(i, "present", "encoder.value")).get() as OnnxTensor
                    }
                }

                val oldResult = decoderResult
                decoderResult = decoderSession?.run(decoderInput)
                oldResult?.close()
                inputIDsTensor.close() // Close input tensor immediately

                val logits = decoderResult?.get("logits")?.get() as OnnxTensor
                val logitsBuffer = logits.floatBuffer
                currentMax = Utils.findMaxIndex(logitsBuffer)
                completeOutput.add(currentMax)
                j++
            }
            Log.d("WhisperRecognizer", "Decoder loop finished in ${System.currentTimeMillis() - startTime}ms")

            // Detokenizer
            if (completeOutput.isNotEmpty()) {
                val sequences = completeOutput.toIntArray()
                val detokInputs = mapOf("sequences" to OnnxTensor.createTensor(env, IntBuffer.wrap(sequences), longArrayOf(1, 1, sequences.size.toLong())))
                val detokOutputs = detokenizerSession?.run(detokInputs) ?: return
                val textResult = detokOutputs.get(0).value as Array<Array<String>>
                val finalText = correctText(textResult[0][0])
                
                mainHandler.post {
                    synchronized(lock) {
                        callbacks.forEach { it.onSpeechRecognizedResult(finalText, request.languageCode, 1.0, true) }
                    }
                }
                detokOutputs.close()
            }

            audioTensor.close()
            initOutputs.close()
            encoderOutputs.close()
            cacheInitResult.close()
            decoderResult?.close()

        } catch (e: Exception) {
            Log.e("WhisperRecognizer", "Recognition error", e)
            mainHandler.post {
                synchronized(lock) {
                    callbacks.forEach { it.onError(intArrayOf(ErrorCodes.ERROR_EXECUTING_MODEL), 0) }
                }
            }
        }
    }

    private fun correctText(text: String): String {
        return text.replace(Regex("<\\|[^>]*\\|> "), "").trim().replaceFirstChar { it.uppercase() }
    }

    companion object {
        const val UNDEFINED_TEXT = "[(und)]"
    }

    private data class DataContainer(val data: FloatArray, val languageCode: String)
}

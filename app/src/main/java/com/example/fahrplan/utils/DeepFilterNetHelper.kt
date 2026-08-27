package com.example.fahrplan.utils

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

class DeepFilterNetHelper(private val context: Context) {
    private var env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private var session: OrtSession? = null

    // DeepFilterNet strictly requires frames of 480 samples (10ms at 48kHz).
    private val frameSamples = 480
    private val frameBytes = frameSamples * 2

    // Buffer to hold incoming audio that might not align perfectly with 960 bytes
    private val buffer = ByteBuffer.allocate(frameBytes * 20).order(ByteOrder.LITTLE_ENDIAN)

    // State tensors for recurrent processing
    private val states = mutableMapOf<String, OnnxTensor>()
    
    // We expect 4 state tensors in DFv3: states_0, states_1, states_2, states_3
    // Note: Model may use 'output_states_X' or 'out_states_X' depending on export.

    init {
        try {
            val modelBytes = context.assets.open("deepfilter_v3.onnx").readBytes()
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(4)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                addConfigEntry("session.intra_op.allow_spinning", "1")
            }
            session = env.createSession(modelBytes, options)
            Log.i(TAG, "DeepFilterNet v3 initialized successfully")
            initializeStates()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize DeepFilterNet", e)
        }
    }

    private fun initializeStates() {
        val currentSession = session ?: return
        val inputNames = currentSession.inputNames
        
        // If the model requires states but they aren't initialized, ORT will crash.
        // We'll create zero-filled tensors for any input starting with "states_"
        inputNames.forEach { name ->
            if (name.startsWith("states_")) {
                val info = currentSession.inputInfo[name]?.info as? ai.onnxruntime.TensorInfo
                info?.let {
                    val shape = it.shape
                    val size = shape.reduce { acc, l -> acc * l.coerceAtLeast(1) }.toInt()
                    val zeroData = FloatArray(size)
                    val tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(zeroData), shape)
                    states[name] = tensor
                }
            }
        }
    }

    fun process(pcmData: ByteArray, strength: Float = 1.0f): ByteArray {
        val currentSession = session ?: return pcmData
        if (strength <= 0.0f) return pcmData

        buffer.put(pcmData)
        buffer.flip()

        val outputStream = ByteArrayOutputStream()
        val chunkBytes = ByteArray(frameBytes)
        val originalChunkFloats = FloatArray(frameSamples)
        val processedChunkFloats = FloatArray(frameSamples)

        // Process audio exactly 960 bytes at a time
        while (buffer.remaining() >= frameBytes) {
            buffer.get(chunkBytes)

            // Convert to Floats
            for (i in 0 until frameSamples) {
                val low = chunkBytes[i * 2].toInt() and 0xFF
                val high = chunkBytes[i * 2 + 1].toInt() shl 8
                val sample = (high or low).toShort().toFloat() / 32768.0f
                originalChunkFloats[i] = sample
                processedChunkFloats[i] = sample
            }

            try {
                // 1. Prepare inputs
                val inputs = mutableMapOf<String, OnnxTensor>()
                val inputShape = longArrayOf(1, frameSamples.toLong())
                val inputTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(processedChunkFloats), inputShape)
                inputs["input"] = inputTensor
                
                // 2. Add recurrent states
                states.forEach { (name, tensor) -> inputs[name] = tensor }

                // 3. Run Inference
                val result = currentSession.run(inputs)
                
                // 4. Extract Output Audio
                val outputValue = result.get("output").get()
                val outputTensor = outputValue as OnnxTensor
                val floatBuffer = outputTensor.floatBuffer
                floatBuffer.get(processedChunkFloats)
                
                // NEW: Mix dry and wet signals based on strength
                if (strength < 1.0f) {
                    for (i in 0 until frameSamples) {
                        processedChunkFloats[i] = (processedChunkFloats[i] * strength) + (originalChunkFloats[i] * (1.0f - strength))
                    }
                }
                
                // Monitor signal changes
                var sumSq = 0f
                processedChunkFloats.forEach { sumSq += it * it }
                val rms = Math.sqrt((sumSq / frameSamples).toDouble())
                Log.d(TAG, "Processed 10ms frame | Output RMS: ${String.format("%.4f", rms)}")

                // 5. Update States for next frame
                states.keys.forEach { name ->
                    val outName = if (currentSession.outputNames.contains("out_$name")) "out_$name" else "output_$name"
                    result.get(outName).ifPresent { newValue ->
                        val newState = newValue as OnnxTensor
                        val clonedState = OnnxTensor.createTensor(env, newState.floatBuffer, newState.info.shape)
                        states[name]?.close()
                        states[name] = clonedState
                    }
                }

                inputTensor.close()
                result.close()

                // Convert back to PCM
                for (i in 0 until frameSamples) {
                    val sample = (processedChunkFloats[i] * 32767.0f).toInt().coerceIn(-32768, 32767).toShort()
                    chunkBytes[i * 2] = (sample.toInt() and 0xFF).toByte()
                    chunkBytes[i * 2 + 1] = (sample.toInt() ushr 8).toByte()
                }
                
                // CRITICAL: We overwrite the original audio if DeepFilter is on. 
                // Adding a log to verify we are actually writing processed data.
                if (outputStream.size() == 0) Log.v(TAG, "First frame processed and written")
                
                outputStream.write(chunkBytes)

            } catch (e: Exception) {
                Log.e(TAG, "DeepFilterNet processing error in loop", e)
                outputStream.write(chunkBytes)
            }
        }

        buffer.compact()
        return outputStream.toByteArray()
    }

    fun release() {
        states.values.forEach { it.close() }
        states.clear()
        session?.close()
    }

    companion object {
        private const val TAG = "DeepFilterNetHelper"
    }
}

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

    // DeepFilterNet v3 recurrent state array (45,304 floats)
    private val stateSize = 45304
    private var stateArray = FloatArray(stateSize)

    init {
        try {
            val modelBytes = context.assets.open("deepfilter_v3.onnx").readBytes()
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                addConfigEntry("session.intra_op.allow_spinning", "0")
            }
            session = env.createSession(modelBytes, options)
            Log.i(TAG, "DeepFilterNet v3 initialized successfully. Inputs: ${session?.inputNames}, Outputs: ${session?.outputNames}")

            // Pre-warm the ONNX session up front so toggling mid-recording is instantaneous
            warmupSession()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize DeepFilterNet", e)
        }
    }

    private fun warmupSession() {
        val currentSession = session ?: return
        try {
            val dummyInput = FloatArray(frameSamples)
            val dummyState = FloatArray(stateSize)

            val inputTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(dummyInput),
                longArrayOf(frameSamples.toLong())
            )
            val statesTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(dummyState),
                longArrayOf(stateSize.toLong())
            )
            val attenTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(floatArrayOf(0.0f)),
                longArrayOf(1)
            )

            val inputs = mapOf(
                "input_frame" to inputTensor,
                "states" to statesTensor,
                "atten_lim_db" to attenTensor
            )

            val result = currentSession.run(inputs)
            result.close()
            inputTensor.close()
            statesTensor.close()
            attenTensor.close()

            // Reset recurrent state back to zero
            stateArray = FloatArray(stateSize)
            buffer.clear()
            Log.i(TAG, "DeepFilterNet v3 ONNX session pre-warmed successfully.")
        } catch (e: Exception) {
            Log.w(TAG, "DeepFilterNet session warmup failed", e)
        }
    }

    fun reset() {
        stateArray = FloatArray(stateSize)
        buffer.clear()
    }

    @Synchronized
    fun process(pcmData: ByteArray, strength: Float = 1.0f): ByteArray {
        val currentSession = session ?: return pcmData
        if (strength <= 0.0f) return pcmData

        // Failsafe: Prevent stale buffer accumulation if deepFilter was toggled on mid-stream
        if (buffer.position() > frameBytes * 10) {
            buffer.clear()
        }

        buffer.put(pcmData)
        buffer.flip()

        val outputStream = ByteArrayOutputStream()
        val chunkBytes = ByteArray(frameBytes)
        val originalChunkFloats = FloatArray(frameSamples)
        val processedChunkFloats = FloatArray(frameSamples)

        // Process audio exactly 960 bytes (480 samples) at a time
        while (buffer.remaining() >= frameBytes) {
            buffer.get(chunkBytes)

            // Convert 16-bit PCM (little-endian) to Float [-1.0f, 1.0f]
            for (i in 0 until frameSamples) {
                val low = chunkBytes[i * 2].toInt() and 0xFF
                val high = chunkBytes[i * 2 + 1].toInt() shl 8
                val sample = (high or low).toShort().toFloat() / 32768.0f
                originalChunkFloats[i] = sample
                processedChunkFloats[i] = sample
            }

            try {
                // 1. Prepare ONNX input tensors
                val inputTensor = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(processedChunkFloats),
                    longArrayOf(frameSamples.toLong())
                )
                val statesTensor = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(stateArray),
                    longArrayOf(stateSize.toLong())
                )
                val attenTensor = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(floatArrayOf(0.0f)),
                    longArrayOf(1)
                )

                val inputs = mapOf(
                    "input_frame" to inputTensor,
                    "states" to statesTensor,
                    "atten_lim_db" to attenTensor
                )

                // 2. Run Inference
                val result = currentSession.run(inputs)

                // 3. Extract Output Audio
                val outputValue = result.get("enhanced_audio_frame").orElseThrow {
                    IllegalStateException("Output enhanced_audio_frame missing")
                } as OnnxTensor
                outputValue.floatBuffer.get(processedChunkFloats)

                // 4. Update recurrent states for next frame
                val newStatesValue = result.get("new_states").orElseThrow {
                    IllegalStateException("Output new_states missing")
                } as OnnxTensor
                newStatesValue.floatBuffer.get(stateArray)

                // 5. Clean up ONNX tensors and result container
                inputTensor.close()
                statesTensor.close()
                attenTensor.close()
                result.close()

                // Mix dry and wet signals based on strength
                if (strength < 1.0f) {
                    for (i in 0 until frameSamples) {
                        processedChunkFloats[i] = (processedChunkFloats[i] * strength) + (originalChunkFloats[i] * (1.0f - strength))
                    }
                }

                // Convert Float [-1.0f, 1.0f] back to 16-bit PCM (little-endian)
                for (i in 0 until frameSamples) {
                    val sample = (processedChunkFloats[i] * 32767.0f).toInt().coerceIn(-32768, 32767).toShort()
                    chunkBytes[i * 2] = (sample.toInt() and 0xFF).toByte()
                    chunkBytes[i * 2 + 1] = (sample.toInt() ushr 8).toByte()
                }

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
        session?.close()
        session = null
    }

    companion object {
        private const val TAG = "DeepFilterNetHelper"
    }
}

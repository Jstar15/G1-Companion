package com.jstar.g1companion.utils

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

            try {
                val inputs = mapOf(
                    "input_frame" to inputTensor,
                    "states" to statesTensor,
                    "atten_lim_db" to attenTensor
                )
                currentSession.run(inputs).close()
            } finally {
                inputTensor.close()
                statesTensor.close()
                attenTensor.close()
            }

            // Reset recurrent state back to zero
            stateArray = FloatArray(stateSize)
            buffer.clear()
            Log.i(TAG, "DeepFilterNet v3 ONNX session pre-warmed successfully.")
        } catch (e: Exception) {
            Log.w(TAG, "DeepFilterNet session warmup failed", e)
        }
    }

    /** Clears recurrent state and any partially buffered audio. */
    @Synchronized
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

        val outputStream = ByteArrayOutputStream(pcmData.size + frameBytes)
        var offset = 0
        // Feed the ring buffer in pieces that fit. A packet larger than the 19,200-byte buffer
        // used to throw BufferOverflowException mid-recording.
        while (offset < pcmData.size) {
            val take = minOf(buffer.remaining(), pcmData.size - offset)
            buffer.put(pcmData, offset, take)
            offset += take
            drainFullFrames(currentSession, strength, outputStream)
        }
        return outputStream.toByteArray()
    }

    /** Processes every complete 960-byte frame currently buffered. */
    private fun drainFullFrames(
        currentSession: OrtSession,
        strength: Float,
        outputStream: ByteArrayOutputStream
    ) {
        if (buffer.position() < frameBytes) return

        val chunkBytes = ByteArray(frameBytes)
        val originalChunkFloats = FloatArray(frameSamples)
        val processedChunkFloats = FloatArray(frameSamples)

        buffer.flip()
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

            var inputRef: OnnxTensor? = null
            var statesRef: OnnxTensor? = null
            var attenRef: OnnxTensor? = null
            var resultRef: OrtSession.Result? = null
            try {
                // 1. Prepare ONNX input tensors
                val inputTensor = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(processedChunkFloats),
                    longArrayOf(frameSamples.toLong())
                )
                inputRef = inputTensor
                val statesTensor = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(stateArray),
                    longArrayOf(stateSize.toLong())
                )
                statesRef = statesTensor
                val attenTensor = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(floatArrayOf(0.0f)),
                    longArrayOf(1)
                )
                attenRef = attenTensor

                val inputs = mapOf(
                    "input_frame" to inputTensor,
                    "states" to statesTensor,
                    "atten_lim_db" to attenTensor
                )

                // 2. Run Inference
                val result = currentSession.run(inputs)
                resultRef = result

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
                sanitizeState()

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
            } finally {
                // Every per-frame tensor and the result container must be released even when the
                // inference or the output extraction throws; this leaked up to 100 tensors/sentence.
                runCatching { resultRef?.close() }
                runCatching { inputRef?.close() }
                runCatching { statesRef?.close() }
                runCatching { attenRef?.close() }
            }
        }
        buffer.compact()
    }

    /**
     * A single non-finite recurrent state poisons every later frame (NaN spreads through the
     * network). Zero just the offending entries so audio keeps flowing.
     */
    private fun sanitizeState() {
        var repaired = 0
        for (i in stateArray.indices) {
            if (!stateArray[i].isFinite()) {
                stateArray[i] = 0.0f
                repaired++
            }
        }
        if (repaired > 0) {
            Log.w(TAG, "DeepFilterNet recurrent state had $repaired non-finite values; zeroed them")
        }
    }

    @Synchronized
    fun release() {
        session?.close()
        session = null
    }

    companion object {
        private const val TAG = "DeepFilterNetHelper"
    }
}

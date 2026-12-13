package com.jstar.g1companion.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * On-device Silero VAD v5 ONNX wrapper (512-sample chunks + 64-sample context @ 16 kHz).
 * Runs in ~0.5–1.0 ms per 32 ms chunk on CPU. Fails open (returns 1.0f) if unavailable.
 */
class SileroVadHelper(context: Context) {

    companion object {
        private const val TAG = "SileroVadHelper"
        private const val CHUNK_SIZE = 512
        private const val CONTEXT_SIZE = 64
        private const val STATE_SIZE = 2 * 1 * 128
        private const val SR_16K = 16_000L
    }

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private var session: OrtSession? = null

    private var state = FloatArray(STATE_SIZE)
    private var context64 = FloatArray(CONTEXT_SIZE)
    private val pending = FloatArray(CHUNK_SIZE * 8)
    private var pendingLen = 0
    private val chunkInput = FloatArray(CONTEXT_SIZE + CHUNK_SIZE)

    @Volatile
    var isReady: Boolean = false
        private set

    @Volatile
    var lastProb: Float = 0f
        private set

    init {
        try {
            val bytes = context.assets.open("silero_vad.onnx").readBytes()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(1)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                addConfigEntry("session.intra_op.allow_spinning", "0")
            }
            session = env.createSession(bytes, opts)
            isReady = true
            Log.i(TAG, "Silero VAD v5 ONNX initialized")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize Silero VAD v5 ONNX", e)
            isReady = false
        }
    }

    @Synchronized
    fun reset() {
        state.fill(0f)
        context64.fill(0f)
        pendingLen = 0
        lastProb = 0f
    }

    /**
     * Feeds 16 kHz float audio (with optional [preGain] for quiet G1 mics) and returns
     * the max Silero speech probability [0..1] observed across all complete 512-sample chunks.
     */
    @Synchronized
    fun process16k(samples: FloatArray, preGain: Float = 1.0f): Float {
        val sess = session ?: return 1.0f
        if (samples.isEmpty()) return lastProb

        var maxProb = -1f
        var offset = 0
        while (offset < samples.size) {
            val space = pending.size - pendingLen
            val take = (samples.size - offset).coerceAtMost(space)
            if (preGain == 1.0f) {
                System.arraycopy(samples, offset, pending, pendingLen, take)
            } else {
                for (i in 0 until take) {
                    pending[pendingLen + i] = (samples[offset + i] * preGain).coerceIn(-1f, 1f)
                }
            }
            pendingLen += take
            offset += take

            var readPos = 0
            while (pendingLen - readPos >= CHUNK_SIZE) {
                val prob = runChunk(sess, pending, readPos)
                if (prob > maxProb) maxProb = prob
                readPos += CHUNK_SIZE
            }
            if (readPos > 0) {
                val rem = pendingLen - readPos
                if (rem > 0) {
                    System.arraycopy(pending, readPos, pending, 0, rem)
                }
                pendingLen = rem
            }
        }

        if (maxProb >= 0f) {
            lastProb = maxProb
        }
        return lastProb
    }

    private fun runChunk(sess: OrtSession, src: FloatArray, srcOffset: Int): Float {
        return try {
            System.arraycopy(context64, 0, chunkInput, 0, CONTEXT_SIZE)
            System.arraycopy(src, srcOffset, chunkInput, CONTEXT_SIZE, CHUNK_SIZE)
            System.arraycopy(src, srcOffset + CHUNK_SIZE - CONTEXT_SIZE, context64, 0, CONTEXT_SIZE)

            val inputTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(chunkInput),
                longArrayOf(1L, (CONTEXT_SIZE + CHUNK_SIZE).toLong())
            )
            val stateTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(state),
                longArrayOf(2L, 1L, 128L)
            )
            val srTensor = OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(longArrayOf(SR_16K)),
                longArrayOf()
            )

            try {
                sess.run(mapOf("input" to inputTensor, "state" to stateTensor, "sr" to srTensor)).use { res ->
                    @Suppress("UNCHECKED_CAST")
                    val outArr = res[0].value as Array<FloatArray>
                    val prob = outArr[0][0].let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f }

                    @Suppress("UNCHECKED_CAST")
                    val nextState = res[1].value as Array<Array<FloatArray>>
                    var idx = 0
                    for (i in 0 until 2) {
                        val row = nextState[i][0]
                        System.arraycopy(row, 0, state, idx, 128)
                        idx += 128
                    }
                    prob
                }
            } finally {
                inputTensor.close()
                stateTensor.close()
                srTensor.close()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Silero VAD inference failed, failing open", e)
            1.0f
        }
    }

    @Synchronized
    fun release() {
        runCatching { session?.close() }
        session = null
        isReady = false
    }
}

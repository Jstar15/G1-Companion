package com.jstar.g1companion.assistant

import java.io.Closeable
import java.nio.charset.StandardCharsets

/**
 * Thread-safe JNI wrapper around `llama.cpp` (`liblfm_llama.so`) for running Liquid AI's
 * `LFM3-1.7B-Q4_K_M.gguf` locally on-device.
 *
 * All native calls are serialized under a single monitor, and streamed tokens cross JNI as raw
 * UTF-8 `ByteArray`s so 4-byte UTF-8 emojis or Thai/CJK characters can never trigger an ART
 * Modified-UTF-8 abort.
 */
class LfmLlamaNative : Closeable {

    interface TokenSink {
        /** Invoked from native code with raw UTF-8 bytes of the next piece; return false to abort. */
        fun onTokenBytes(utf8: ByteArray): Boolean
    }

    @Volatile
    private var handle: Long = 0L

    @Volatile
    private var loadedModelPath: String? = null

    private val lock = Any()
    private val abortLock = Any()

    fun isLoaded(modelPath: String): Boolean =
        handle != 0L && loadedModelPath == modelPath

    fun load(modelPath: String, nCtx: Int = 4096, nThreads: Int = 4): Boolean = synchronized(lock) {
        if (handle != 0L && loadedModelPath == modelPath) return true
        releaseLocked()
        nativeInitBackend()
        val ptr = nativeLoadModel(modelPath, nCtx, nThreads)
        if (ptr == 0L) return false
        handle = ptr
        loadedModelPath = modelPath
        true
    }

    /**
     * Generates a completion for [prompt], streaming decoded UTF-8 pieces to [onToken].
     * Returns the full generated text (including any `<think>` / `<tool_call>` tags).
     */
    fun generate(
        prompt: String,
        maxTokens: Int = Lfm3ChatProtocol.DEFAULT_MAX_TOKENS,
        temperature: Float = Lfm3ChatProtocol.DEFAULT_TEMPERATURE,
        topK: Int = Lfm3ChatProtocol.DEFAULT_TOP_K,
        repeatPenalty: Float = Lfm3ChatProtocol.DEFAULT_REPEAT_PENALTY,
        clearMemory: Boolean = true,
        onToken: (String) -> Boolean = { true }
    ): String = synchronized(lock) {
        val ptr = handle
        if (ptr == 0L) return ""
        val sb = StringBuilder()
        val promptBytes = prompt.toByteArray(StandardCharsets.UTF_8)
        nativeGenerate(
            ptr,
            promptBytes,
            maxTokens,
            temperature,
            topK,
            repeatPenalty,
            clearMemory,
            object : TokenSink {
                override fun onTokenBytes(utf8: ByteArray): Boolean {
                    val piece = String(utf8, StandardCharsets.UTF_8)
                    sb.append(piece)
                    return onToken(piece)
                }
            }
        )
        sb.toString()
    }

    /** Requests early cancellation of an in-flight generation (safe to call from any thread). */
    fun abort() = synchronized(abortLock) {
        val ptr = handle
        if (ptr != 0L) {
            nativeAbort(ptr)
        }
    }

    override fun close() = synchronized(lock) {
        releaseLocked()
    }

    private fun releaseLocked() {
        val ptr = synchronized(abortLock) {
            val current = handle
            handle = 0L
            loadedModelPath = null
            current
        }
        if (ptr != 0L) {
            nativeFreeModel(ptr)
        }
    }

    private external fun nativeInitBackend()
    private external fun nativeLoadModel(modelPath: String, nCtx: Int, nThreads: Int): Long
    private external fun nativeGenerate(
        handle: Long,
        promptUtf8: ByteArray,
        maxTokens: Int,
        temperature: Float,
        topK: Int,
        repeatPenalty: Float,
        clearMemory: Boolean,
        sink: TokenSink
    )
    private external fun nativeAbort(handle: Long)
    private external fun nativeFreeModel(handle: Long)

    companion object {
        init {
            System.loadLibrary("lfm_llama")
        }
    }
}

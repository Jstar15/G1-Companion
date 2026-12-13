package com.jstar.g1companion.audio

import java.util.ArrayDeque

/**
 * Zero-delay speech gate with a causal pre-roll ring buffer (default 400ms) and hangover tail (default 500ms).
 *
 * - Does NOT delay live speech: pre-roll holds past frames in a ring buffer and flushes them
 *   in a single burst the instant Silero VAD opens, then streams live frames with 0ms buffering delay.
 * - For Android SpeechRecognizer `EXTRA_AUDIO_SOURCE` pipes, set [emitSilenceWhenClosed] = true
 *   so the pipe receives digital zeros (never stalls or triggers ERROR_AUDIO).
 * - For Cloud Whisper WebSockets, set [emitSilenceWhenClosed] = false to skip sending dead air
 *   and cut API costs.
 */
class PreRollSpeechGate(
    private val openThresh: Float = 0.45f,
    private val closeThresh: Float = 0.25f,
    private val preRollFrames: Int = 4,
    private val hangoverFrames: Int = 5
) {
    private val preRollBuffer = ArrayDeque<ByteArray>(preRollFrames + 1)

    @Volatile
    var isOpen: Boolean = false
        private set

    private var hangoverRemaining: Int = 0
    private var totalFrames: Long = 0L
    private var sentFrames: Long = 0L

    val sentRatio: Float
        get() = if (totalFrames == 0L) 1f else sentFrames.toFloat() / totalFrames.toFloat()

    fun reset() {
        preRollBuffer.clear()
        isOpen = false
        hangoverRemaining = 0
        totalFrames = 0L
        sentFrames = 0L
    }

    fun process(
        pcmFrame: ByteArray,
        speechProb: Float,
        emitSilenceWhenClosed: Boolean
    ): List<ByteArray> {
        totalFrames++

        if (!isOpen) {
            if (speechProb >= openThresh) {
                isOpen = true
                hangoverRemaining = hangoverFrames
                val out = ArrayList<ByteArray>(preRollBuffer.size + 1)
                while (preRollBuffer.isNotEmpty()) {
                    out.add(preRollBuffer.removeFirst())
                    sentFrames++
                }
                out.add(pcmFrame)
                sentFrames++
                return out
            } else {
                if (preRollFrames > 0) {
                    if (preRollBuffer.size >= preRollFrames) {
                        preRollBuffer.removeFirst()
                    }
                    preRollBuffer.addLast(pcmFrame.copyOf())
                }
                return if (emitSilenceWhenClosed) {
                    listOf(ByteArray(pcmFrame.size))
                } else {
                    emptyList()
                }
            }
        } else {
            if (speechProb >= closeThresh) {
                hangoverRemaining = hangoverFrames
                sentFrames++
                return listOf(pcmFrame)
            } else if (hangoverRemaining > 0) {
                hangoverRemaining--
                sentFrames++
                return listOf(pcmFrame)
            } else {
                isOpen = false
                if (preRollFrames > 0) {
                    if (preRollBuffer.size >= preRollFrames) {
                        preRollBuffer.removeFirst()
                    }
                    preRollBuffer.addLast(pcmFrame.copyOf())
                }
                return if (emitSilenceWhenClosed) {
                    listOf(ByteArray(pcmFrame.size))
                } else {
                    emptyList()
                }
            }
        }
    }
}

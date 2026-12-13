package com.jstar.g1companion.utils.textstabilizer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Turns a streaming partial transcript into stable chunks, debouncing the tail.
 *
 * All mutable state (`lastCommittedText`, `debounceJob`, the strategy) is guarded by one private
 * monitor. The debounce coroutine runs on a background dispatcher while `processTranscript` is called
 * from the recogniser callback, so the two used to read/write the strategy and the job reference
 * concurrently.
 *
 * [onCommit] is invoked **outside** the monitor: it pushes text to the glasses and updates UI state,
 * so calling it while holding the lock risked deadlocking against a caller that re-enters.
 */
class TranscriptStabilizer(
    var debounceDelayMs: Long = 1000L,
    private val onCommit: (chunk: String, remainder: String) -> Unit
) {
    private val lock = Any()

    private var lastCommittedText = ""
    private var debounceJob: Job? = null
    private var activeStrategy: ChunkingStrategy? = null
    private var activeLanguageCode: String? = null

    private fun getStrategy(languageCode: String): ChunkingStrategy {
        if (activeStrategy == null || activeLanguageCode != languageCode) {
            activeLanguageCode = languageCode
            activeStrategy = ChunkingStrategyFactory.getStrategy(languageCode, debounceDelayMs)
        }
        return activeStrategy!!
    }

    fun processTranscript(text: String, languageCode: String, scope: CoroutineScope) {
        val trimmedText = text.trim()

        if (trimmedText.isEmpty()) {
            // Cancel the pending debounce: otherwise the delayed commit fired after the transcript
            // had already been cleared and pushed the stale line back onto the glasses.
            synchronized(lock) {
                debounceJob?.cancel()
                debounceJob = null
                lastCommittedText = ""
                activeStrategy?.reset()
            }
            return
        }

        val chunkResult = synchronized(lock) {
            debounceJob?.cancel()
            getStrategy(languageCode).evaluate(trimmedText)
        }

        if (chunkResult != null) {
            commitAndKeep(chunkResult.toCommit, chunkResult.remainder)
            return
        }

        val job = scope.launch {
            delay(debounceDelayMs)
            val timedOutResult = synchronized(lock) {
                val currentTime = System.currentTimeMillis()
                activeStrategy?.evaluate(trimmedText, currentTime + debounceDelayMs)
            }
            if (timedOutResult != null) {
                commitAndKeep(timedOutResult.toCommit, timedOutResult.remainder)
            } else {
                flush(trimmedText)
            }
        }
        synchronized(lock) {
            debounceJob = job
        }
    }

    private fun flush(text: String) {
        val trimmed = text.trim()
        if (trimmed.isNotEmpty()) {
            commitAndKeep(trimmed, "")
        }
    }

    private fun commitAndKeep(chunk: String, remainder: String) {
        val trimmedChunk = chunk.trim()

        if (trimmedChunk.isEmpty()) return

        synchronized(lock) {
            lastCommittedText = trimmedChunk
            activeStrategy?.reset()
        }
        // Outside the monitor on purpose: see the class comment.
        onCommit(trimmedChunk, remainder)
    }

    fun clear() {
        synchronized(lock) {
            lastCommittedText = ""
            activeStrategy?.reset()
            debounceJob?.cancel()
            debounceJob = null
        }
    }
}

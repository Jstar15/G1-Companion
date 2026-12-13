package com.example.fahrplan.utils.textstabilizer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class TranscriptStabilizer(
    var debounceDelayMs: Long = 1000L,
    private val onCommit: (chunk: String, remainder: String) -> Unit
) {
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

    @Synchronized
    fun processTranscript(text: String, languageCode: String, scope: CoroutineScope) {
        val trimmedText = text.trim()

        if (trimmedText.isEmpty()) {
            // Cancel the pending debounce: otherwise the delayed commit fired after the transcript
            // had already been cleared and pushed the stale line back onto the glasses.
            debounceJob?.cancel()
            debounceJob = null
            lastCommittedText = ""
            activeStrategy?.reset()
            return
        }

        debounceJob?.cancel()

        val strategy = getStrategy(languageCode)
        val chunkResult = strategy.evaluate(trimmedText)

        if (chunkResult != null) {
            commitAndKeep(chunkResult.toCommit, chunkResult.remainder)
            return
        }

        debounceJob = scope.launch {
            delay(debounceDelayMs)
            val currentTime = System.currentTimeMillis()
            val timedOutResult = strategy.evaluate(trimmedText, currentTime + debounceDelayMs)
            if (timedOutResult != null) {
                commitAndKeep(timedOutResult.toCommit, timedOutResult.remainder)
            } else {
                flush(trimmedText)
            }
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

        lastCommittedText = trimmedChunk
        activeStrategy?.reset()
        onCommit(trimmedChunk, remainder)
    }

    @Synchronized
    fun clear() {
        lastCommittedText = ""
        activeStrategy?.reset()
        debounceJob?.cancel()
        debounceJob = null
    }
}

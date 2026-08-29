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

    fun processTranscript(text: String, languageCode: String, scope: CoroutineScope) {
        val trimmedText = text.trim()

        if (trimmedText.isEmpty()) {
            lastCommittedText = ""
            activeStrategy?.reset()
            return
        }

        if (trimmedText == lastCommittedText) return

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
        if (trimmed.isNotEmpty() && trimmed != lastCommittedText) {
            commitAndKeep(trimmed, "")
        }
    }

    private fun commitAndKeep(chunk: String, remainder: String) {
        val trimmedChunk = chunk.trim()

        if (trimmedChunk.isEmpty() || trimmedChunk == lastCommittedText) return

        lastCommittedText = trimmedChunk
        activeStrategy?.reset()
        onCommit(trimmedChunk, remainder)
    }

    fun clear() {
        lastCommittedText = ""
        activeStrategy?.reset()
        debounceJob?.cancel()
    }
}

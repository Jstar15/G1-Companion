package com.example.fahrplan.utils

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class TranscriptStabilizer(
    private val onCommit: (chunk: String, remainder: String) -> Unit
) {
    private var lastCommittedText = ""
    private var debounceJob: Job? = null

    fun processTranscript(text: String, languageCode: String, scope: CoroutineScope) {
        val trimmedText = text.trim()

        // If the text is empty, it means the buffer was cleared. Reset deduplication.
        if (trimmedText.isEmpty()) {
            lastCommittedText = ""
            return
        }

        // Prevent processing exact duplicate chunks
        if (trimmedText == lastCommittedText) return

        // Cancel any pending flush since the user is still actively speaking
        debounceJob?.cancel()

        val hasHardPunctuation = trimmedText.contains(Regex("[.?!]"))

        if (languageCode == "th") {
            // Thai Logic: Wait for 3 segments, then split off the first 2
            val segments = trimmedText.split(Regex("[\\s+.?!]")).filter { it.isNotEmpty() }
            if (segments.size >= 3) {
                val toCommit = segments.take(2).joinToString(" ")
                val secondSegment = segments[1]
                val searchStart = trimmedText.indexOf(segments[0])
                val firstTwoEndIndex = trimmedText.indexOf(secondSegment, searchStart) + secondSegment.length
                val remainder = trimmedText.substring(firstTwoEndIndex).trim()

                commitAndKeep(toCommit, remainder)
                return
            }
        } else {
            // Standard Logic (All other languages): Commit on punctuation or length
            if (hasHardPunctuation || trimmedText.length >= 100) {
                commitAndKeep(trimmedText, "")
                return
            }
        }

        // If we reach here, no rules were triggered yet. Start the silence timer!
        // If the user stops talking for 1 second (1000ms), flush the remaining text to translation.
        debounceJob = scope.launch {
            delay(1000)
            flush(trimmedText)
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
        onCommit(trimmedChunk, remainder)
    }

    fun clear() {
        lastCommittedText = ""
        debounceJob?.cancel()
    }
}
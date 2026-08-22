package com.example.fahrplan.utils

class TranscriptStabilizer(
    private val onCommit: (chunk: String, remainder: String) -> Unit
) {
    private var lastCommittedText = ""

    fun processTranscript(text: String) {
        if (text.isEmpty() || text == lastCommittedText) return

        val segments = text.trim().split(Regex("[\\s+.?!]")).filter { it.isNotEmpty() }
        val hasHardPunctuation = text.contains(Regex("[.?!]"))

        if (segments.size >= 3) {
            val toCommit = segments.take(2).joinToString(" ")
            val secondSegment = segments[1]
            val searchStart = text.indexOf(segments[0])
            val firstTwoEndIndex = text.indexOf(secondSegment, searchStart) + secondSegment.length
            val remainder = text.substring(firstTwoEndIndex).trim()

            commitAndKeep(toCommit, remainder)
        } else if (hasHardPunctuation || text.length >= 100) {
            commitAndKeep(text, "")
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
    }
}
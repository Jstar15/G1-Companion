package com.example.fahrplan.utils.textstabilizer

/**
 * Standard Strategy: For English, German, Latin languages, etc.
 * - Splits on hard sentence boundaries (. ? ! \n)
 * - Avoids cutting mid-sentence on soft punctuation (commas, colons, etc.)
 * - Splits on word boundary if uncommitted text exceeds max character limit (120 chars)
 * - Timeout fallback: If text doesn't update for [timeoutMs] (default 1000ms / 1 sec), commit as last resort.
 */
class StandardChunkingStrategy(
    private val maxChunkLength: Int = 120,
    private val timeoutMs: Long = 1000L
) : ChunkingStrategy {

    private var lastText: String = ""
    private var lastUpdatedMs: Long = 0L

    override fun evaluate(text: String, currentTimeMs: Long): ChunkResult? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            reset()
            return null
        }

        if (trimmed != lastText) {
            lastText = trimmed
            lastUpdatedMs = currentTimeMs
        }

        // 1. Hard sentence punctuation (. ? ! \n)
        val hardMatch = HARD_PUNCT_REGEX.find(trimmed)
        if (hardMatch != null) {
            val boundaryIndex = hardMatch.range.last + 1
            val toCommit = trimmed.substring(0, boundaryIndex).trim()
            val remainder = trimmed.substring(boundaryIndex).trim()
            if (toCommit.isNotEmpty()) {
                reset()
                return ChunkResult(toCommit, remainder)
            }
        }

        // 2. Max length fallback: split at last space before maxChunkLength
        if (trimmed.length >= maxChunkLength) {
            val searchArea = trimmed.substring(0, maxChunkLength.coerceAtMost(trimmed.length))
            val lastSpace = searchArea.lastIndexOf(' ')
            val boundaryIndex = if (lastSpace > 0) lastSpace else maxChunkLength

            val toCommit = trimmed.substring(0, boundaryIndex).trim()
            val remainder = trimmed.substring(boundaryIndex).trim()

            if (toCommit.isNotEmpty()) {
                reset()
                return ChunkResult(toCommit, remainder)
            }
        }

        // 3. Timeout fallback: if text doesn't update for timeoutMs (1 second), send to translate as a last resort
        if (lastUpdatedMs > 0L && (currentTimeMs - lastUpdatedMs >= timeoutMs)) {
            reset()
            return ChunkResult(trimmed, "")
        }

        return null
    }

    override fun reset() {
        lastText = ""
        lastUpdatedMs = 0L
    }

    companion object {
        // Hard sentence boundaries: . ? ! \n (excluding decimal numbers like 3.14)
        private val HARD_PUNCT_REGEX = Regex("(?<!\\d)[.?!\\n](?!\\d)")
    }
}

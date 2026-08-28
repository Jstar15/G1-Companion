package com.example.fahrplan.utils.textstabilizer

/**
 * Standard Strategy: For English, German, Latin languages, etc.
 * - Splits on hard sentence boundaries (. ? ! \n)
 * - Avoids cutting mid-sentence on soft punctuation (commas, colons, etc.)
 * - Splits on word boundary if uncommitted text exceeds max character limit (120 chars)
 */
class StandardChunkingStrategy(
    private val maxChunkLength: Int = 120,
) : ChunkingStrategy {
    override fun evaluate(text: String): ChunkResult? {
        // 1. Hard sentence punctuation (. ? ! \n)
        val hardMatch = HARD_PUNCT_REGEX.find(text)
        if (hardMatch != null) {
            val boundaryIndex = hardMatch.range.last + 1
            val toCommit = text.substring(0, boundaryIndex).trim()
            val remainder = text.substring(boundaryIndex).trim()
            if (toCommit.isNotEmpty()) {
                return ChunkResult(toCommit, remainder)
            }
        }

        // 2. Max length fallback: split at last space before maxChunkLength
        if (text.length >= maxChunkLength) {
            val searchArea = text.substring(0, maxChunkLength.coerceAtMost(text.length))
            val lastSpace = searchArea.lastIndexOf(' ')
            val boundaryIndex = if (lastSpace > 0) lastSpace else maxChunkLength

            val toCommit = text.substring(0, boundaryIndex).trim()
            val remainder = text.substring(boundaryIndex).trim()

            if (toCommit.isNotEmpty()) {
                return ChunkResult(toCommit, remainder)
            }
        }

        return null
    }

    companion object {
        // Hard sentence boundaries: . ? ! \n (excluding decimal numbers like 3.14)
        private val HARD_PUNCT_REGEX = Regex("(?<!\\d)[,.?!\\n](?!\\d)")
    }
}

package com.example.fahrplan.utils.textstabilizer

/**
 * Standard Strategy: For English, German, Latin languages, etc.
 * - Splits on hard sentence boundaries (. ? ! \n)
 * - Splits on soft clause boundaries (, ; : —) when followed by space or at end of text,
 *   avoiding numbers like 1,000 or 3.14
 * - Splits on word boundary if uncommitted text exceeds max character limit (60 chars)
 */
class StandardChunkingStrategy(
    private val maxChunkLength: Int = 60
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

        // 2. Soft clause punctuation (, ; : —) followed by space or end of string
        val softMatch = SOFT_PUNCT_REGEX.find(text)
        if (softMatch != null) {
            val boundaryIndex = softMatch.range.first + 1
            val toCommit = text.substring(0, boundaryIndex).trim()
            val remainder = text.substring(boundaryIndex).trim()
            if (toCommit.isNotEmpty()) {
                return ChunkResult(toCommit, remainder)
            }
        }

        // 3. Max length fallback: split at last space before maxChunkLength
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
        private val HARD_PUNCT_REGEX = Regex("(?<!\\d)[.?!\\n](?!\\d)")

        // Soft clause boundaries: , ; : — followed by space or end of string (excluding thousands like 1,000)
        private val SOFT_PUNCT_REGEX = Regex("(?<!\\d)[,;:—](?=\\s|$)")
    }
}

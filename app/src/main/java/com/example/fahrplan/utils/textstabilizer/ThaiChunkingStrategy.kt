package com.example.fahrplan.utils.textstabilizer

/**
 * Thai Strategy: Words are not separated by spaces, but phrases and sentences are.
 * We commit as soon as we detect a space or explicit punctuation.
 */
class ThaiChunkingStrategy : ChunkingStrategy {
    override fun evaluate(text: String): ChunkResult? {
        val match = Regex("[\\s.?!]+").find(text)

        if (match != null) {
            val boundaryIndex = match.range.last + 1

            val toCommit = text.substring(0, boundaryIndex).trim()
            val remainder = text.substring(boundaryIndex).trim()

            if (toCommit.isNotEmpty()) {
                return ChunkResult(toCommit, remainder)
            }
        }

        if (text.length >= 100) {
            return ChunkResult(text, "")
        }

        return null
    }
}

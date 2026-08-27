package com.example.fahrplan.utils.textstabilizer

/**
 * Standard Strategy: For English, German, etc.
 * Waits for hard punctuation (. ? !) or a maximum character limit.
 */
class StandardChunkingStrategy : ChunkingStrategy {
    override fun evaluate(text: String): ChunkResult? {
        val match = Regex("[.?!]").find(text)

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

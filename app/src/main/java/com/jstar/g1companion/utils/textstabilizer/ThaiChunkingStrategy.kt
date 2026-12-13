package com.jstar.g1companion.utils.textstabilizer

/**
 * Thai Strategy: Words are not separated by spaces, but phrases and sentences are.
 * We commit as soon as we detect a space or explicit punctuation.
 * Timeout fallback: If text doesn't update for [timeoutMs] (default 1000ms / 1 sec), commit as last resort.
 */
class ThaiChunkingStrategy(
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

        val match = PUNCT_OR_SPACE_REGEX.find(trimmed)
        if (match != null) {
            val boundaryIndex = match.range.last + 1
            val toCommit = trimmed.substring(0, boundaryIndex).trim()
            val remainder = trimmed.substring(boundaryIndex).trim()

            if (toCommit.isNotEmpty()) {
                reset()
                return ChunkResult(toCommit, remainder)
            }
        }

        if (trimmed.length >= 100) {
            reset()
            return ChunkResult(trimmed, "")
        }

        // Timeout fallback: if text doesn't update for timeoutMs (1 second), send to translate as a last resort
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
        private val PUNCT_OR_SPACE_REGEX = Regex("[\\s.?!,;:\\u3002\\uFF01\\uFF1F\\uFF0C\\u0E2F]+")
    }
}

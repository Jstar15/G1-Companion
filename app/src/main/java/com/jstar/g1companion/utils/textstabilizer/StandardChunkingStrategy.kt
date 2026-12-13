package com.jstar.g1companion.utils.textstabilizer

/**
 * Standard Strategy: For English, German, Latin languages, etc.
 * - Splits on hard sentence boundaries (. ? ! \n and CJK 。 ！？)
 * - Splits on soft clause boundaries (commas, semicolons, colons, dashes, etc.) when followed by space/text
 * - Avoids breaking numbers (e.g. 1,000 or 3.14)
 * - Splits on soft punctuation or word boundary if text exceeds max character limit
 * - Timeout fallback: If text doesn't update for [timeoutMs] (default 1000ms), commit as last resort.
 */
class StandardChunkingStrategy(
    private val maxChunkLength: Int = 100,
    private val minSoftChunkLength: Int = 10,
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

        // 1. Check for earliest hard or soft boundary
        val hardMatch = HARD_PUNCT_REGEX.find(trimmed)
        val softMatch = SOFT_PUNCT_REGEX.find(trimmed)

        val hardIndex = hardMatch?.let { it.range.last + 1 }
        val softIndex = softMatch?.let {
            val idx = it.range.last + 1
            val toCommit = trimmed.substring(0, idx).trim()
            val remainder = trimmed.substring(idx).trim()
            if (toCommit.isNotEmpty() && (remainder.isNotEmpty() || toCommit.length >= minSoftChunkLength)) {
                idx
            } else null
        }

        val boundaryIndex = when {
            hardIndex != null && softIndex != null -> minOf(hardIndex, softIndex)
            hardIndex != null -> hardIndex
            softIndex != null -> softIndex
            else -> null
        }

        if (boundaryIndex != null) {
            val toCommit = trimmed.substring(0, boundaryIndex).trim()
            val remainder = trimmed.substring(boundaryIndex).trim()
            if (toCommit.isNotEmpty()) {
                reset()
                return ChunkResult(toCommit, remainder)
            }
        }

        // 2. Max length fallback: split at last soft punct or space before maxChunkLength
        if (trimmed.length >= maxChunkLength) {
            val searchArea = trimmed.substring(0, maxChunkLength.coerceAtMost(trimmed.length))
            val lastSoft = SOFT_PUNCT_REGEX.findAll(searchArea).lastOrNull()
            val fallbackBoundary = if (lastSoft != null && lastSoft.range.last > 0) {
                lastSoft.range.last + 1
            } else {
                val lastSpace = searchArea.lastIndexOf(' ')
                if (lastSpace > 0) lastSpace else maxChunkLength
            }

            val toCommit = trimmed.substring(0, fallbackBoundary).trim()
            val remainder = trimmed.substring(fallbackBoundary).trim()

            if (toCommit.isNotEmpty()) {
                reset()
                return ChunkResult(toCommit, remainder)
            }
        }

        // 3. Timeout fallback: if text doesn't update for timeoutMs (1 second), send as last resort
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
        // Hard sentence boundaries: . ? ! \n 。 ！ ？ (excluding decimal numbers like 3.14)
        private val HARD_PUNCT_REGEX = Regex("[.?!\\n\\u3002\\uFF01\\uFF1F](?!\\d)")

        // Soft clause boundaries: , ; : — – ， 、 ； ： (excluding numbers like 1,000)
        private val SOFT_PUNCT_REGEX = Regex("(?<!\\d)[,;:—–](?!\\d)(?=\\s|$)|[，、；：]")
    }
}

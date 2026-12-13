package com.jstar.g1companion.utils.textstabilizer

/**
 * English Strategy: Optimized for English speech-to-text live translation.
 * - Splits on hard sentence boundaries (. ? ! \n) with abbreviation and decimal number protection.
 * - Splits on soft clause boundaries (commas, semicolons, colons, dashes) when minSoftChunkLength is met.
 * - Splits on English connective words/conjunctions (and, but, because, so, which, that, when, while, etc.)
 *   before the connective word when minConnectiveChunkLength is met.
 * - Max character length cap fallback.
 * - Timeout fallback: If text doesn't update for [timeoutMs] (default 1000ms), commit as last resort.
 */
class EnglishChunkingStrategy(
    private val maxChunkLength: Int = 100,
    private val minSoftChunkLength: Int = 10,
    private val minConnectiveChunkLength: Int = 15,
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

        // 1. Hard sentence boundary
        val hardBoundaryIndex = findHardBoundary(trimmed)

        // 2. Soft clause boundary
        val softBoundaryIndex = findSoftBoundary(trimmed)

        // 3. Connective word boundary
        val connectiveBoundaryIndex = findConnectiveBoundary(trimmed)

        // Pick the earliest valid boundary among hard, soft, and connective
        val candidateIndices = listOfNotNull(hardBoundaryIndex, softBoundaryIndex, connectiveBoundaryIndex)
        val earliestBoundary = candidateIndices.minOrNull()

        if (earliestBoundary != null) {
            val toCommit = trimmed.substring(0, earliestBoundary).trim()
            val remainder = trimmed.substring(earliestBoundary).trim()
            if (toCommit.isNotEmpty()) {
                reset()
                return ChunkResult(toCommit, remainder)
            }
        }

        // 4. Max length fallback: split at last soft boundary, connective, or space before maxChunkLength
        if (trimmed.length >= maxChunkLength) {
            val searchArea = trimmed.substring(0, maxChunkLength.coerceAtMost(trimmed.length))
            val fallbackBoundary = findFallbackBoundary(searchArea)

            val toCommit = trimmed.substring(0, fallbackBoundary).trim()
            val remainder = trimmed.substring(fallbackBoundary).trim()

            if (toCommit.isNotEmpty()) {
                reset()
                return ChunkResult(toCommit, remainder)
            }
        }

        // 5. Timeout fallback: if text doesn't update for timeoutMs (1 sec), commit as last resort
        if (lastUpdatedMs > 0L && (currentTimeMs - lastUpdatedMs >= timeoutMs)) {
            reset()
            return ChunkResult(trimmed, "")
        }

        return null
    }

    private fun findHardBoundary(text: String): Int? {
        for (match in HARD_PUNCT_REGEX.findAll(text)) {
            val endIdx = match.range.last + 1
            val char = match.value.last()
            if (char == '.') {
                if (isAbbreviation(text, match.range.last)) {
                    continue
                }
            }
            return endIdx
        }
        return null
    }

    private fun findSoftBoundary(text: String): Int? {
        for (match in SOFT_PUNCT_REGEX.findAll(text)) {
            val endIdx = match.range.last + 1
            val toCommit = text.substring(0, endIdx).trim()
            val remainder = text.substring(endIdx).trim()
            if (toCommit.length >= minSoftChunkLength && remainder.isNotEmpty()) {
                return endIdx
            }
        }
        return null
    }

    private fun findConnectiveBoundary(text: String): Int? {
        for (match in CONNECTIVE_REGEX.findAll(text)) {
            val startIdx = match.range.first
            val toCommit = text.substring(0, startIdx).trim()
            val remainder = text.substring(startIdx).trim()
            if (toCommit.length >= minConnectiveChunkLength && remainder.isNotEmpty()) {
                return startIdx
            }
        }
        return null
    }

    private fun findFallbackBoundary(searchArea: String): Int {
        val lastSoft = SOFT_PUNCT_REGEX.findAll(searchArea).lastOrNull()
        if (lastSoft != null && lastSoft.range.last > 0) {
            return lastSoft.range.last + 1
        }
        val lastConnective = CONNECTIVE_REGEX.findAll(searchArea).lastOrNull()
        if (lastConnective != null && lastConnective.range.first > 0) {
            return lastConnective.range.first
        }
        val lastSpace = searchArea.lastIndexOf(' ')
        if (lastSpace > 0) {
            return lastSpace
        }
        return searchArea.length
    }

    private fun isAbbreviation(text: String, periodIndex: Int): Boolean {
        var start = periodIndex - 1
        while (start >= 0 && text[start].isLetter()) {
            start--
        }
        val word = text.substring(start + 1, periodIndex).lowercase()
        if (ABBREVIATIONS.contains(word)) return true

        if (periodIndex >= 3) {
            val snippet = text.substring((periodIndex - 4).coerceAtLeast(0), periodIndex + 1).lowercase()
            if (snippet.endsWith("e.g.") || snippet.endsWith("i.e.") || snippet.endsWith("u.s.") || snippet.endsWith("u.k.")) {
                return true
            }
        }
        return false
    }

    override fun reset() {
        lastText = ""
        lastUpdatedMs = 0L
    }

    companion object {
        // Hard sentence boundaries: . ? ! \n (excluding numbers like 3.14)
        private val HARD_PUNCT_REGEX = Regex("[.?!\\n](?!\\d)")

        // Soft clause boundaries: , ; : — – (excluding numbers like 1,000)
        private val SOFT_PUNCT_REGEX = Regex("(?<!\\d)[,;:—–](?!\\d)(?=\\s|$)")

        // English connectives/conjunctions
        private val CONNECTIVE_REGEX = Regex(
            "(?i)(?<=\\s|^)(?:and|but|or|nor|so|yet|because|although|though|while|when|where|which|that|since|unless|however|therefore|instead|then|also|besides)(?=\\s|$)"
        )

        private val ABBREVIATIONS = setOf(
            "mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st",
            "eg", "ie", "etc", "vs", "us", "uk",
            "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec",
            "co", "corp", "inc", "ltd", "ave", "rd", "blvd"
        )
    }
}

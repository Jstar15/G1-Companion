package com.jstar.g1companion.ui2.data

/**
 * Pure, deterministic sliding-window voice follower for Teleprompt **AI Mode**.
 *
 * Compares the most recent words spoken by the user against a forward lookahead window in the
 * wrapped script lines and advances the active line smoothly as the speaker progresses — never
 * jumping backwards and never leaping blindly far ahead on a single common word ("the", "and").
 */
object TelepromptVoiceMatcher {

    private val WORD_REGEX = Regex("[\\p{L}\\p{N}']+")
    private const val LOOKAHEAD_LINES = 6

    internal fun tokenize(text: String): List<String> =
        WORD_REGEX.findAll(text.lowercase()).map { it.value }.toList()

    /**
     * Given the wrapped [lines], current [currentLine], and latest [spokenText] (partial or final
     * ASR transcript), returns the new target line index (`>= currentLine`).
     */
    fun advanceLineIndex(
        lines: List<String>,
        currentLine: Int,
        spokenText: String
    ): Int {
        if (lines.isEmpty() || spokenText.isBlank()) return currentLine.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        val safeCurrent = currentLine.coerceIn(0, lines.lastIndex)
        val spokenTail = tokenize(spokenText).takeLast(8)
        if (spokenTail.isEmpty()) return safeCurrent

        val maxCandidate = minOf(lines.lastIndex, safeCurrent + LOOKAHEAD_LINES)
        var bestLine = safeCurrent
        var bestScore = 0

        for (lineIdx in safeCurrent..maxCandidate) {
            val lineTokens = tokenize(lines[lineIdx])
            if (lineTokens.isEmpty()) continue

            // Score: count matching tokens, with extra weight for consecutive 2-word bigrams or
            // distinctive (>= 4 char) words so filler words ("a", "to", "the") don't falsely skip.
            val lineSet = lineTokens.toSet()
            var score = 0
            var consecutive = 0
            for (w in spokenTail) {
                if (w in lineSet) {
                    consecutive++
                    score += if (w.length >= 4) 3 else 1
                    if (consecutive >= 2) score += 3
                } else {
                    consecutive = 0
                }
            }

            // Require stronger confidence for jumping ahead than staying on current line
            val distance = lineIdx - safeCurrent
            val threshold = when {
                distance == 0 -> 3
                distance <= 2 -> 5
                else -> 8
            }
            if (score >= threshold && score > bestScore) {
                bestScore = score
                bestLine = lineIdx
            }
        }
        return bestLine
    }
}

package com.jstar.g1companion.translator

/**
 * Removes the "echo" the translation model produces on short, fast ASR chunks.
 *
 * The cloud prompt carries the last few turns as `raw => translated` history. When Parakeet emits
 * two- or three-word fragments back to back, the model frequently answers with the *previous*
 * translation followed by the new one, e.g.
 *
 *   'We'll go into the tradition.'  =>  "There's different names for this. We'll go into the tradition."
 *
 * which renders as the same line twice in a row. The prompt is tightened separately, but a model
 * can always ignore instructions, so the overlap is also stripped deterministically here.
 */
object TranslationDeduper {

    /** Words needed before an overlap counts: stops "and" / "the" from eating a real translation. */
    private const val MIN_OVERLAP_WORDS = 3

    /** Fraction of the candidate suffix that must match before it is treated as an echo. */
    private const val MIN_OVERLAP_RATIO = 0.8

    /** Lowercase, punctuation-free, single-spaced form used for all comparisons. */
    fun normalize(text: String): String =
        text.lowercase()
            .replace('\u2019', '\'')
            .replace('\u2018', '\'')
            // Hyphens stay attached so "well-known" is one token here and one word in the original
            // text; splitting it into "well known" made the word counts disagree and silently
            // disabled echo stripping for any sentence containing a hyphenated word.
            .replace(Regex("[^\\p{L}\\p{N}'-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    /** True when [current] says exactly what [previous] already said. */
    fun isDuplicate(previous: String, current: String): Boolean {
        val prev = normalize(previous)
        return prev.isNotEmpty() && prev == normalize(current)
    }

    /**
     * Drops a leading restatement of [previous] from [current].
     *
     * Scans the word-suffixes of [previous] (whole line first, then shorter tails such as its last
     * sentence) and strips the longest one that [current] opens with. Matching is fuzzy at 80 % so a
     * rewritten echo ("There's ..." for "There are ...") is still recognised.
     *
     * @return the trimmed remainder, "" when [current] is nothing but a repeat of [previous],
     *         or [current] unchanged when there is no real overlap.
     */
    fun stripLeadingRepeat(previous: String, current: String): String {
        val currentOriginal = current.trim()
        val prevWords = normalize(previous).split(' ').filter { it.isNotEmpty() }
        val currentWords = normalize(currentOriginal).split(' ').filter { it.isNotEmpty() }
        if (prevWords.isEmpty() || currentWords.isEmpty()) return currentOriginal
        if (currentWords == prevWords) return ""
        if (currentWords.size <= MIN_OVERLAP_WORDS) return currentOriginal

        // Only strip when normalisation kept word boundaries intact. Scripts without spaces (Thai)
        // and scripts whose marks are not letters split into many normalised tokens per real word,
        // and dropping "words" by index would chop the string mid-word.
        val originalWords = currentOriginal.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (originalWords.size != currentWords.size) return currentOriginal

        for (start in 0..(prevWords.size - MIN_OVERLAP_WORDS)) {
            val candidate = prevWords.subList(start, prevWords.size)
            if (candidate.size < MIN_OVERLAP_WORDS) continue
            if (currentWords.size <= candidate.size) continue

            val compared = currentWords.take(candidate.size)
            val matched = compared.indices.count { compared[it] == candidate[it] }
            if (matched < MIN_OVERLAP_WORDS) continue
            if (matched.toDouble() / candidate.size < MIN_OVERLAP_RATIO) continue

            // Strip the same word count off the ORIGINAL text so casing/punctuation survive.
            if (originalWords.size <= candidate.size) return ""
            return originalWords.drop(candidate.size).joinToString(" ").trim()
        }
        return currentOriginal
    }

    /**
     * Convenience for the commit path: the text to display for [current], or null when the whole
     * translation was a repeat of [previous] and the row should not appear at all.
     */
    fun dedupeForDisplay(previous: String, current: String): String? {
        if (previous.isBlank()) return current.trim()
        val stripped = stripLeadingRepeat(previous, current)
        return stripped.ifBlank { null }
    }
}

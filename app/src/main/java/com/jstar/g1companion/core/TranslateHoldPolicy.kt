package com.jstar.g1companion.core

/**
 * How long a translated line stays on the G1 HUD before the panes are blanked.
 *
 * The glasses hold a static page until something overwrites it, so leaving the last translation up
 * forever keeps a lit display (and the 12 s keep-alive) running for no benefit. Blanking after the
 * text has comfortably been read saves that power, and the next translation wakes the HUD again.
 *
 * The budget is deliberately generous - roughly 1.5x a comfortable reading pace - because the same
 * rule has to cover scripts read at very different speeds (Latin, Thai, CJK, Arabic) and a line that
 * disappears while it is still being read is far worse than a second or two of extra display time.
 */
object TranslateHoldPolicy {

    /** Fixed grace on top of the per-character budget (glance + refocus time). */
    private const val BASE_MS = 1_800L

    /** Latin/space-delimited scripts, ~8 characters per second. */
    private const val PER_CHAR_MS = 120L

    /** Dense scripts (Thai, CJK, Arabic...) carry more per glyph and are read more slowly. */
    private const val PER_CHAR_COMPLEX_SCRIPT_MS = 220L

    const val MIN_MS = 4_000L
    const val MAX_MS = 20_000L

    /**
     * @param displayedText exactly what is on the HUD (whitespace does not count).
     * @param readPaceMultiplier user setting: 0.5 = faster, 1.0 = default, 2.0 = slower.
     * @param complexScript true for bitmap-rendered / non-Latin scripts.
     */
    fun holdMsFor(
        displayedText: String,
        readPaceMultiplier: Float = 1.0f,
        complexScript: Boolean = false
    ): Long {
        val chars = displayedText.count { !it.isWhitespace() }
        val perChar = if (complexScript) PER_CHAR_COMPLEX_SCRIPT_MS else PER_CHAR_MS
        val pace = readPaceMultiplier.coerceIn(0.5f, 3.0f)
        val budgetMs = BASE_MS + chars.toLong() * perChar
        return (budgetMs * pace).toLong().coerceIn(MIN_MS, MAX_MS)
    }
}

package com.jstar.g1companion.translator

/**
 * Local "a different person is talking now" detector.
 *
 * The cloud engine can answer this itself - its JSON has a `new_speaker` field and the system prompt
 * asks for it. The offline ONNX translator cannot: NLLB only translates text, so with "Local ONNX"
 * selected the speaker marker never appeared at all (the phrase flag was only ever set from the cloud
 * reply). There is no diarization model bundled, so this uses the one signal the pipeline already has:
 * conversational turn-taking. A new turn almost always starts after a pause, and a pause only ends an
 * utterance when the speaker actually finished a sentence.
 *
 * Deliberately conservative: a long silence is required, and a medium silence only counts when the
 * previous chunk ended with terminal punctuation. That keeps a mid-monologue breath pause from being
 * reported as a different person.
 */
class SpeakerTurnDetector(
    /** A silence at least this long is a turn boundary on its own. */
    private val strongGapMs: Long = 3_500L,
    /** A silence at least this long is a turn boundary when the previous sentence had clearly ended. */
    private val sentenceGapMs: Long = 1_500L
) {

    /**
     * @param previousText the last utterance handed to the engine, or null when this is the first one
     * @param gapMs silence between the end of [previousText] and the start of the new utterance
     */
    fun isNewTurn(previousText: String?, gapMs: Long): Boolean {
        val previous = previousText?.trim().orEmpty()
        if (previous.isEmpty()) return false
        if (gapMs < 0L) return false
        if (gapMs >= strongGapMs) return true
        if (gapMs < sentenceGapMs) return false
        return endsSentence(previous)
    }

    private fun endsSentence(text: String): Boolean {
        val last = text.lastOrNull() ?: return false
        return last in TERMINAL_PUNCTUATION
    }

    companion object {
        /**
         * Latin + CJK + Thai sentence terminators. Thai rarely uses a full stop but does use the
         * ellipsis-like paiyannoi at the end of a paragraph, so it is accepted as "finished".
         */
        private val TERMINAL_PUNCTUATION = charArrayOf(
            '.', '!', '?', '\u2026',      // . ! ? …
            '\u3002', '\uFF01', '\uFF1F', // 。！？
            '\u0E2F'                      // ฯ
        )
    }
}

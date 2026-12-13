package com.jstar.g1companion.utils

internal object WhisperTranscriptFilter {
    fun isUseful(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false

        // 1. Filter out text entirely in brackets or parentheses (hallucinations/annotations)
        if ((trimmed.startsWith("[") && trimmed.endsWith("]")) ||
            (trimmed.startsWith("(") && trimmed.endsWith(")"))) {
            return false
        }

        // 2. Filter out heavy repetitions like "oh oh oh oh"
        val words = trimmed.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size >= 3) {
            val firstWord = words[0]
            if (words.all { it == firstWord }) {
                return false
            }
        }

        val normalized = trimmed
            .lowercase()
            .replace("_", " ")
            .replace("[", "")
            .replace("]", "")
            .replace("(", "")
            .replace(")", "")
            .trim()

        val rubbishSet = setOf(
            "blank audio",
            "no speech",
            "nospeech",
            "silence",
            "silent",
            "audio blank",
            "blank",
            "music",
            "♪",
            "inaudible",
            "background noise",
            "laughter",
            "noise",
            "thank you for watching", // Common hallucination
            "you"
        )

        return normalized !in rubbishSet
    }

    fun trimToMaxLength(text: String, maxLength: Int): String =
        if (text.length > maxLength) text.takeLast(maxLength) else text
}

/**
 * Tracks which realtime-ASR items already streamed `.delta` text.
 *
 * The Realtime API sends incremental `...transcription.delta` events and then one
 * `...transcription.completed` event that repeats the **whole** utterance. Appending both put every
 * phrase into the transcript twice ("hello worldhello world"), so a completed event may only be
 * appended when no delta arrived for that item — while `onFinalPhrase` must still always fire, or the
 * walkie pipeline loses the final phrase entirely.
 *
 * Pure Kotlin (no Android APIs) so it is unit-testable on the JVM.
 */
internal class RealtimeTranscriptDeduper(private val maxTrackedItems: Int = 64) {
    // Insertion-ordered so the oldest item can be evicted once the bound is reached.
    private val itemsWithDeltas = LinkedHashSet<String>()

    /** Records that [itemId] streamed text through `.delta` events. */
    @Synchronized
    fun onDelta(itemId: String) {
        if (itemId.isBlank()) return
        itemsWithDeltas.add(itemId)
        // A long session must not grow this set without limit. Evicting the oldest only means a very
        // old completed event could be appended twice, which is far better than unbounded memory.
        while (itemsWithDeltas.size > maxTrackedItems) {
            val oldest = itemsWithDeltas.firstOrNull() ?: break
            itemsWithDeltas.remove(oldest)
        }
    }

    /**
     * True when the completed utterance still has to be appended to the running transcript, i.e. no
     * delta was seen for [itemId]. The item is forgotten either way.
     */
    @Synchronized
    fun shouldAppendOnCompleted(itemId: String): Boolean {
        if (itemId.isBlank()) return true
        return !itemsWithDeltas.remove(itemId)
    }

    @Synchronized
    fun clear() {
        itemsWithDeltas.clear()
    }

    @Synchronized
    fun trackedCount(): Int = itemsWithDeltas.size
}

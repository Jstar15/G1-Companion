package com.example.fahrplan.utils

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

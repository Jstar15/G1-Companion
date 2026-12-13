package com.jstar.g1companion.core

/**
 * Simple, language-agnostic 3-line HUD page composer for Live Translation.
 *
 * Rules:
 * 1. If the HUD is empty or the silence gap exceeds [silenceResetMs], start a fresh page.
 * 2. Otherwise, if appending the new phrase fits within [maxLines] at [maxCharsPerLine],
 *    append it in-place so existing words stay anchored for the reader.
 * 3. If it would overflow [maxLines], turn cleanly to a fresh page with the new phrase.
 */
class TranslateHudBuffer(
    private val maxLines: Int = 3,
    private val silenceResetMs: Long = 4500L
) {
    data class Update(
        val textToDisplay: String,
        val appended: Boolean
    )

    private var currentText: String = ""
    private var lastUpdateMs: Long = 0L

    fun clear() {
        currentText = ""
        lastUpdateMs = 0L
    }

    fun push(
        newPhrase: String,
        maxCharsPerLine: Int,
        nowMs: Long = System.currentTimeMillis(),
        forceNewPage: Boolean = false,
        prefixOnNewPage: String = ""
    ): Update {
        val cleaned = newPhrase.replace(Regex("\\s+"), " ").trim()
        if (cleaned.isEmpty()) {
            return Update(currentText, appended = false)
        }

        val timedOut = lastUpdateMs > 0L && (nowMs - lastUpdateMs > silenceResetMs)
        if (forceNewPage || currentText.isEmpty() || timedOut) {
            val displayBase = if (forceNewPage && prefixOnNewPage.isNotEmpty()) {
                "$prefixOnNewPage$cleaned"
            } else {
                cleaned
            }
            currentText = displayBase
            lastUpdateMs = nowMs
            return Update(formatLines(displayBase, maxCharsPerLine).takeLast(maxLines).joinToString("\n"), appended = false)
        }

        val combined = "$currentText $cleaned"
        val combinedLines = formatLines(combined, maxCharsPerLine)
        return if (combinedLines.size <= maxLines) {
            currentText = combined
            lastUpdateMs = nowMs
            Update(combinedLines.joinToString("\n"), appended = true)
        } else {
            currentText = cleaned
            lastUpdateMs = nowMs
            Update(formatLines(cleaned, maxCharsPerLine).takeLast(maxLines).joinToString("\n"), appended = false)
        }
    }

    companion object {
        fun formatLines(text: String, maxCharsPerLine: Int): List<String> {
            val limit = maxCharsPerLine.coerceAtLeast(1)
            val words = text.replace(Regex("\\s+"), " ").trim().split(" ")
            if (words.isEmpty() || words.first().isEmpty()) return emptyList()

            val lines = mutableListOf<String>()
            var currentLine = StringBuilder()

            for (word in words) {
                var remaining = word
                while (remaining.length > limit) {
                    if (currentLine.isNotEmpty()) {
                        lines.add(currentLine.toString())
                        currentLine = StringBuilder()
                    }
                    lines.add(remaining.take(limit))
                    remaining = remaining.drop(limit)
                }
                if (remaining.isEmpty()) continue

                if (currentLine.isEmpty()) {
                    currentLine.append(remaining)
                } else if (currentLine.length + 1 + remaining.length <= limit) {
                    currentLine.append(" ").append(remaining)
                } else {
                    lines.add(currentLine.toString())
                    currentLine = StringBuilder(remaining)
                }
            }
            if (currentLine.isNotEmpty()) {
                lines.add(currentLine.toString())
            }
            return lines
        }
    }
}

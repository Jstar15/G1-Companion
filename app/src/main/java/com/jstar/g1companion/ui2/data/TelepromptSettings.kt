package com.jstar.g1companion.ui2.data

import android.content.Context

/** Scrolling behaviour of the Teleprompt, mirroring the reference settings sheet. */
enum class TelepromptMode { AI, Manual, Auto }

/**
 * Teleprompt preferences: the reference sheet's mode/speed/countdown plus our text-size control,
 * which changes how many characters fit per lens line (fewer characters => larger type).
 */
data class TelepromptSettings(
    val mode: TelepromptMode = TelepromptMode.Auto,
    val wordsPerMinute: Int = 160,
    val countdownSeconds: Int = 0,
    val charsPerLine: Int = 38,
    val loop: Boolean = false
)

object TelepromptPreferences {
    private const val PREFS = "teleprompt_prefs"
    private const val KEY_MODE = "mode"
    private const val KEY_WPM = "wpm"
    private const val KEY_COUNTDOWN = "countdown"
    private const val KEY_CHARS = "chars_per_line"
    private const val KEY_LOOP = "loop"

    fun load(context: Context): TelepromptSettings {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return TelepromptSettings(
            mode = runCatching {
                TelepromptMode.valueOf(prefs.getString(KEY_MODE, TelepromptMode.Auto.name)!!)
            }.getOrDefault(TelepromptMode.Auto),
            wordsPerMinute = prefs.getInt(KEY_WPM, 160),
            countdownSeconds = prefs.getInt(KEY_COUNTDOWN, 0),
            charsPerLine = prefs.getInt(KEY_CHARS, 38),
            loop = prefs.getBoolean(KEY_LOOP, false)
        )
    }

    fun save(context: Context, settings: TelepromptSettings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, settings.mode.name)
            .putInt(KEY_WPM, settings.wordsPerMinute)
            .putInt(KEY_COUNTDOWN, settings.countdownSeconds)
            .putInt(KEY_CHARS, settings.charsPerLine)
            .putBoolean(KEY_LOOP, settings.loop)
            .apply()
    }
}

/** Text shaping for the lens: wrapping to the chosen line width and time estimates. */
object TelepromptLayout {

    /** Wraps every paragraph to at most [charsPerLine] characters on word boundaries. */
    fun wrapLines(text: String, charsPerLine: Int): List<String> {
        val width = charsPerLine.coerceIn(12, 80)
        val result = mutableListOf<String>()
        text.split("\n").forEach { paragraph ->
            val words = paragraph.trim().split(" ").filter { it.isNotEmpty() }
            if (words.isEmpty()) {
                result.add("")
                return@forEach
            }
            var current = StringBuilder()
            words.forEach { word ->
                when {
                    current.isEmpty() -> current.append(word)
                    current.length + 1 + word.length <= width -> current.append(' ').append(word)
                    else -> {
                        result.add(current.toString())
                        current = StringBuilder(word)
                    }
                }
            }
            if (current.isNotEmpty()) result.add(current.toString())
        }
        return result
    }

    /** `0:42` style estimate for a script at the chosen speed. */
    fun estimateClock(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        return String.format(java.util.Locale.UK, "%d:%02d", safe / 60, safe % 60)
    }

    /** Seconds to read [wordCount] words at [wordsPerMinute]. */
    fun estimatedSeconds(wordCount: Int, wordsPerMinute: Int): Int =
        if (wordsPerMinute <= 0) 0 else ((wordCount.toDouble() / wordsPerMinute) * 60.0).toInt()

    /**
     * Delay between scroll steps: the window advances by one line each time, so this is the time to
     * read a single line at the chosen speed (~5.5 characters per word).
     */
    fun windowDelayMillis(charsPerLine: Int, wordsPerMinute: Int): Long {
        val wordsPerLine = (charsPerLine.coerceIn(12, 80) / 5.5).coerceAtLeast(2.0)
        val seconds = (wordsPerLine / wordsPerMinute.coerceAtLeast(40)) * 60.0
        return (seconds * 1000).toLong().coerceIn(1_200L, 6_000L)
    }
}

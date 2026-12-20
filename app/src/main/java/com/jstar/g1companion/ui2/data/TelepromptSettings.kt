package com.jstar.g1companion.ui2.data

import android.content.Context
import kotlin.math.roundToInt

/** Scrolling behaviour of the Teleprompt, mirroring the reference settings sheet. */
enum class TelepromptMode { AI, Manual, Auto }

/**
 * Teleprompt preferences matching the official Even Realities G1 Teleprompter:
 * - Scrolling Text: AI / Manual / Auto
 * - Speed (Auto): 90..240 wpm (default 160 wpm)
 * - Countdown: 0s / 5s / 10s
 * - Loop: Off / On
 * - Width slider: `widthFraction` (`0.35f..1.0f` -> `charsPerLine` 20..44), narrowing and
 *   centering the text column on both phone and glasses lenses.
 * - Files menu: `autoResumeToLastPosition` + `sortBy` (`Last Modified` / `Created Time`).
 */
data class TelepromptSettings(
    val mode: TelepromptMode = TelepromptMode.Auto,
    val wordsPerMinute: Int = 160,
    val countdownSeconds: Int = 0,
    val charsPerLine: Int = TelepromptLayout.MAX_LENS_CHARS,
    val widthFraction: Float = 1.0f,
    val loop: Boolean = false,
    val autoResumeToLastPosition: Boolean = true,
    val sortBy: TelepromptSort = TelepromptSort.LAST_MODIFIED
)

object TelepromptPreferences {
    private const val PREFS = "teleprompt_prefs"
    private const val KEY_MODE = "mode"
    private const val KEY_WPM = "wpm"
    private const val KEY_COUNTDOWN = "countdown"
    private const val KEY_CHARS = "chars_per_line"
    private const val KEY_WIDTH = "width_fraction"
    private const val KEY_LOOP = "loop"
    private const val KEY_AUTO_RESUME = "auto_resume"
    private const val KEY_SORT = "sort_by"

    fun load(context: Context): TelepromptSettings {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val width = prefs.getFloat(KEY_WIDTH, 1.0f).coerceIn(TelepromptLayout.MIN_WIDTH_FRACTION, 1.0f)
        val chars = prefs.getInt(KEY_CHARS, TelepromptLayout.widthFractionToChars(width))
            .coerceIn(TelepromptLayout.MIN_LENS_CHARS, TelepromptLayout.MAX_LENS_CHARS)
        return TelepromptSettings(
            mode = runCatching {
                TelepromptMode.valueOf(prefs.getString(KEY_MODE, TelepromptMode.Auto.name)!!)
            }.getOrDefault(TelepromptMode.Auto),
            wordsPerMinute = prefs.getInt(KEY_WPM, 160).coerceIn(90, 240),
            countdownSeconds = prefs.getInt(KEY_COUNTDOWN, 0),
            charsPerLine = chars,
            widthFraction = width,
            loop = prefs.getBoolean(KEY_LOOP, false),
            autoResumeToLastPosition = prefs.getBoolean(KEY_AUTO_RESUME, true),
            sortBy = runCatching {
                TelepromptSort.valueOf(prefs.getString(KEY_SORT, TelepromptSort.LAST_MODIFIED.name)!!)
            }.getOrDefault(TelepromptSort.LAST_MODIFIED)
        )
    }

    fun save(context: Context, settings: TelepromptSettings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, settings.mode.name)
            .putInt(KEY_WPM, settings.wordsPerMinute)
            .putInt(KEY_COUNTDOWN, settings.countdownSeconds)
            .putInt(KEY_CHARS, settings.charsPerLine)
            .putFloat(KEY_WIDTH, settings.widthFraction)
            .putBoolean(KEY_LOOP, settings.loop)
            .putBoolean(KEY_AUTO_RESUME, settings.autoResumeToLastPosition)
            .putString(KEY_SORT, settings.sortBy.name)
            .apply()
    }
}

/** Text shaping for the lens: wrapping to the chosen line width, centering, and time estimates. */
object TelepromptLayout {
    const val MIN_WIDTH_FRACTION = 0.40f
    /** Safe G1 FW 1.6.6 native teleprompter column width (~488 px proportional canvas). */
    const val MIN_LENS_CHARS = 18
    const val MAX_LENS_CHARS = 36
    const val VISIBLE_LENS_LINES = 5
    const val WINDOW_SEND_LINES = 5

    fun widthFractionToChars(fraction: Float): Int {
        val f = fraction.coerceIn(MIN_WIDTH_FRACTION, 1.0f)
        val t = (f - MIN_WIDTH_FRACTION) / (1.0f - MIN_WIDTH_FRACTION)
        return (MIN_LENS_CHARS + t * (MAX_LENS_CHARS - MIN_LENS_CHARS)).roundToInt()
            .coerceIn(MIN_LENS_CHARS, MAX_LENS_CHARS)
    }

    /**
     * Estimates proportional visual width in average-character units so wide glyphs (`M`, `W`,
     * uppercase letters) never clip off the right edge of the G1 488 px teleprompter canvas.
     */
    fun visualWidth(text: String): Double {
        var total = 0.0
        for (ch in text) {
            total += when {
                ch == 'W' || ch == 'M' || ch == 'm' || ch == 'w' || ch == '@' || ch == '%' -> 1.35
                ch in 'A'..'Z' -> 1.18
                ch == 'i' || ch == 'l' || ch == 't' || ch == 'f' || ch == 'j' || ch == 'r' ||
                    ch == 'I' || ch == '1' || ch == '.' || ch == ',' || ch == '\'' ||
                    ch == '"' || ch == ':' || ch == ';' || ch == '!' || ch == ' ' -> 0.65
                else -> 1.0
            }
        }
        return total
    }

    /** Wraps every paragraph to at most [charsPerLine] visual units on word boundaries. */
    fun wrapLines(text: String, charsPerLine: Int): List<String> {
        val maxVisual = charsPerLine.coerceIn(12, 80).toDouble()
        val result = mutableListOf<String>()
        text.split("\n").forEach { paragraph ->
            val words = paragraph.trim().split(" ").filter { it.isNotEmpty() }
            if (words.isEmpty()) {
                result.add("")
                return@forEach
            }
            var current = StringBuilder()
            var curWidth = 0.0
            val spaceWidth = 0.65
            words.forEach { word ->
                val wWidth = visualWidth(word)
                when {
                    current.isEmpty() -> {
                        current.append(word)
                        curWidth = wWidth
                    }
                    curWidth + spaceWidth + wWidth <= maxVisual -> {
                        current.append(' ').append(word)
                        curWidth += spaceWidth + wWidth
                    }
                    else -> {
                        result.add(current.toString())
                        current = StringBuilder(word)
                        curWidth = wWidth
                    }
                }
            }
            if (current.isNotEmpty()) result.add(current.toString())
        }
        return result
    }

    /**
     * Formats the active lens window starting at [startLine] for the native `0x09` payload.
     *
     * Matches FW 1.6.6 native teleprompter rendering rules:
     * - When [charsPerLine] is narrower than [maxLensChars], each non-blank line is left-padded
     *   with leading ASCII spaces (`0x20`) so the narrower column stays optically centered.
     * - Blank lines are emitted as a single space (`" "`) rather than empty `""` so consecutive
     *   blank lines (`\n\n\n`) never collapse or truncate text below them in the firmware parser.
     * - The window is padded to [windowLines] rows and every row is `\n`-terminated so the final
     *   line of a script is always flushed and rendered on the waveguide.
     */
    fun formatLensWindow(
        lines: List<String>,
        startLine: Int,
        charsPerLine: Int,
        maxLensChars: Int = MAX_LENS_CHARS,
        windowLines: Int = WINDOW_SEND_LINES
    ): String {
        if (lines.isEmpty()) return " \n"
        val safeStart = startLine.coerceIn(0, lines.lastIndex)
        val slice = lines.subList(safeStart, minOf(lines.size, safeStart + windowLines))
        val leadSpaces = ((maxLensChars - charsPerLine.coerceIn(12, maxLensChars)) / 2).coerceAtLeast(0)
        val pad = if (leadSpaces > 0) " ".repeat(leadSpaces) else ""
        val sb = StringBuilder()
        for (i in 0 until windowLines) {
            val line = slice.getOrNull(i)
            if (line.isNullOrBlank()) {
                sb.append(' ')
            } else {
                sb.append(pad).append(line)
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    /** Computes the `0..100` progress percentage byte sent in `0x09` init/update frames. */
    fun progressPercent(startLine: Int, totalLines: Int): Int {
        if (totalLines <= 1) return 0
        val denom = (totalLines - 1).coerceAtLeast(1)
        return ((startLine.coerceIn(0, denom) * 100.0) / denom).roundToInt().coerceIn(0, 100)
    }

    /** `0:42` style estimate for a script at the chosen speed. */
    fun estimateClock(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        return String.format(java.util.Locale.UK, "%d:%02d", safe / 60, safe % 60)
    }

    /** `0:01:00` (`H:MM:SS`) style estimate matching the official Teleprompt settings sheet. */
    fun estimateClockHms(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        val h = safe / 3600
        val m = (safe % 3600) / 60
        val s = safe % 60
        return String.format(java.util.Locale.UK, "%d:%02d:%02d", h, m, s)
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

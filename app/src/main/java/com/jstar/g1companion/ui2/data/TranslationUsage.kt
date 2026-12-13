package com.jstar.g1companion.ui2.data

import android.content.Context
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * Local, offline usage accounting for the Translate page ("4 min monthly / 31 min total" in the
 * reference). We never call Even's servers; numbers come from time spent listening in our own app.
 */
object UsageMath {
    /** Month bucket key, e.g. `2026-12`. */
    fun monthKey(epochMillis: Long): String =
        YearMonth.from(java.time.Instant.ofEpochMilli(epochMillis).atZone(java.time.ZoneId.systemDefault()))
            .format(DateTimeFormatter.ofPattern("yyyy-MM"))

    /**
     * Rolls the monthly bucket when the month changed and adds [addSeconds].
     * Pure so it can be tested without Android.
     *
     * A non-positive delta is ignored rather than subtracted: clock skew or a double-stop used to
     * drive the monthly counter negative, which rendered as a negative "minutes used".
     */
    fun accumulate(
        storedMonthKey: String,
        storedMonthSeconds: Long,
        nowMonthKey: String,
        addSeconds: Long
    ): Pair<Long, Long> {
        val base = if (storedMonthKey == nowMonthKey) storedMonthSeconds else 0L
        val delta = addSeconds.coerceAtLeast(0L)
        return (base.coerceAtLeast(0L) + delta) to delta
    }
}

class TranslationUsageStore(context: Context) {
    private val prefs = context.getSharedPreferences("ui2_usage", Context.MODE_PRIVATE)

    fun addSeconds(seconds: Long, nowMillis: Long = System.currentTimeMillis()) {
        if (seconds <= 0) return
        val key = UsageMath.monthKey(nowMillis)
        val stored = prefs.getString(KEY_MONTH, "") ?: ""
        val monthSeconds = prefs.getLong(KEY_MONTH_SECONDS, 0L)
        val (newMonthSeconds, _) = UsageMath.accumulate(stored, monthSeconds, key, seconds)
        prefs.edit()
            .putString(KEY_MONTH, key)
            .putLong(KEY_MONTH_SECONDS, newMonthSeconds)
            .putLong(KEY_TOTAL_SECONDS, prefs.getLong(KEY_TOTAL_SECONDS, 0L) + seconds)
            .apply()
    }

    fun monthlyMinutes(nowMillis: Long = System.currentTimeMillis()): Long {
        val key = UsageMath.monthKey(nowMillis)
        val stored = prefs.getString(KEY_MONTH, "") ?: ""
        if (stored != key) return 0L
        return prefs.getLong(KEY_MONTH_SECONDS, 0L) / 60L
    }

    fun totalMinutes(): Long = prefs.getLong(KEY_TOTAL_SECONDS, 0L) / 60L

    /** Wipes both counters (used by Reset Options). */
    fun clear() {
        prefs.edit()
            .remove(KEY_MONTH)
            .remove(KEY_MONTH_SECONDS)
            .remove(KEY_TOTAL_SECONDS)
            .apply()
    }

    private companion object {
        const val KEY_MONTH = "month_key"
        const val KEY_MONTH_SECONDS = "month_seconds"
        const val KEY_TOTAL_SECONDS = "total_seconds"
    }
}

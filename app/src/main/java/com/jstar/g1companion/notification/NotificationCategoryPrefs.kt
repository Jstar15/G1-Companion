package com.jstar.g1companion.notification

import android.content.Context

/**
 * Per-category notification filter plus the shared preference storage, mirroring the reference's
 * Notification Filter section (Calendar / Call / Messages / Mail / Apps).
 */
object NotificationCategoryPrefs {
    private const val PREFS = "notification_mirror"
    private const val KEY_DISABLED = "disabled_categories"

    fun disabled(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_DISABLED, emptySet())?.toSet() ?: emptySet()

    fun isEnabled(context: Context, bucket: NotificationCategoryBucket): Boolean =
        bucket.wire !in disabled(context)

    fun setEnabled(context: Context, bucket: NotificationCategoryBucket, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = disabled(context).toMutableSet()
        if (enabled) current.remove(bucket.wire) else current.add(bucket.wire)
        prefs.edit().putStringSet(KEY_DISABLED, current).apply()
    }
}

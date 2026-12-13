package com.jstar.g1companion.notification

import android.content.Context

/**
 * Per-app notification filtering: a blocklist (default: everything allowed) plus the set of packages
 * we have actually seen post notifications, which is what the settings page lists.
 */
object NotificationAppFilter {
    private const val PREFS = "notification_mirror"
    private const val KEY_BLOCKED = "blocked_packages"
    private const val KEY_SEEN = "seen_packages"

    fun blockedPackages(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_BLOCKED, emptySet())?.toSet() ?: emptySet()

    fun isBlocked(context: Context, packageName: String): Boolean =
        blockedPackages(context).contains(packageName)

    fun setBlocked(context: Context, packageName: String, blocked: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = blockedPackages(context).toMutableSet()
        if (blocked) current.add(packageName) else current.remove(packageName)
        prefs.edit().putStringSet(KEY_BLOCKED, current).apply()
    }

    /** Packages seen posting a notification at least once, in the order they were first seen. */
    fun seenPackages(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_SEEN, emptySet())?.sorted() ?: emptyList()

    fun recordSeen(context: Context, packageName: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(KEY_SEEN, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (current.add(packageName)) {
            prefs.edit().putStringSet(KEY_SEEN, current).apply()
        }
    }
}

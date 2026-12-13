package com.jstar.g1companion.notification

import android.content.Context
import android.provider.Settings

/**
 * Shared state for notification mirroring: one preference file read by both the settings UI and the
 * listener service, plus the system-permission check.
 */
object NotificationMirrorPrefs {
    private const val PREFS = "notification_mirror"
    private const val KEY_ENABLED = "mirror_enabled"
    private const val DEFAULT_ENABLED = true
    private const val KEY_TIMEOUT = "timeout_seconds"
    private const val DEFAULT_TIMEOUT = 10

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, DEFAULT_ENABLED)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** How long a mirrored notification stays on the lens before we clear it. */
    fun timeoutSeconds(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_TIMEOUT, DEFAULT_TIMEOUT)

    fun setTimeoutSeconds(context: Context, seconds: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_TIMEOUT, seconds.coerceIn(1, 255)).apply()
    }

    /**
     * True once *our mirror component* is enabled as a notification listener.
     *
     * Access is granted per component, not per package: the Maps listener being enabled does not
     * imply this one is.
     */
    fun hasListenerAccess(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        val component = context.packageName + "/" + NotificationMirrorService::class.java.name
        val shortComponent = context.packageName + "/.notification.NotificationMirrorService"
        return enabled.split(':').any { it.equals(component, true) || it.equals(shortComponent, true) }
    }
}

package com.jstar.g1companion.notification

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.jstar.g1companion.core.G1Runtime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Mirrors phone notifications to the glasses — the phone half of the notification feature.
 *
 * Listening permission is granted by the user in system settings (the app opens that screen from the
 * Notification page). Mirroring obeys the app's own toggle and the [NotificationMirrorFilter] rules so
 * nothing noisy, duplicate or self-generated reaches the lens.
 */
class NotificationMirrorService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val sbn = sbn ?: return
        val enabled = NotificationMirrorPrefs.isEnabled(this)
        val text = extractText(sbn)
        // Learn which apps post notifications so the filter page can list real entries.
        if (enabled && sbn.packageName != packageName) {
            NotificationAppFilter.recordSeen(this, sbn.packageName)
        }
        val blocked = NotificationAppFilter.isBlocked(this, sbn.packageName)
        if (!NotificationMirrorFilter.shouldMirror(
                packageName = sbn.packageName,
                ownPackage = packageName,
                isEnabled = enabled,
                isOngoing = sbn.isOngoing,
                notificationCategory = sbn.notification?.category,
                title = text.first,
                body = text.second,
                recentlyMirrored = recentlyMirrored(sbn),
                isBlocked = blocked,
                disabledCategories = NotificationCategoryPrefs.disabled(this)
            )
        ) {
            return
        }

        Log.d(TAG, "consider ${sbn.packageName} title='${text.first}' body='${text.second}'")

        val repository = G1Runtime.repository
        if (repository == null) {
            Log.d(TAG, "skip: runtime repository not published yet")
            return
        }
        if (!G1Runtime.isConnected()) {
            Log.d(TAG, "skip: glasses not connected")
            return
        }

        val appLabel = runCatching {
            val info = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(sbn.packageName)

        scope.launch {
            val msgId = System.currentTimeMillis().toInt() and 0x7FFFFFFF
            val ok = repository.sendNotification(
                msgId = msgId,
                title = text.first.ifBlank { appLabel },
                message = text.second,
                appIdentifier = sbn.packageName,
                displayName = appLabel
            )
            Log.i(TAG, "mirror ${sbn.packageName} -> glasses: $ok")
            if (ok) {
                // The lens does not always honour its own auto-dismiss, so clear it explicitly.
                delay(NotificationMirrorPrefs.timeoutSeconds(this@NotificationMirrorService) * 1000L)
                repository.clearNotification(msgId)
                Log.i(TAG, "cleared mirrored notification $msgId")
            }
        }
    }

    private fun extractText(sbn: StatusBarNotification): Pair<String, String> {
        val extras = sbn.notification?.extras ?: return "" to ""
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val body = (
            extras.getCharSequence(Notification.EXTRA_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)
            )?.toString().orEmpty()
        return title.trim() to body.trim()
    }

    /** Cheap de-duplication so a re-posted notification does not spam the lens. */
    private fun recentlyMirrored(sbn: StatusBarNotification): Boolean {
        val text = extractText(sbn)
        val key = "${sbn.packageName}|${text.first}|${text.second}|${sbn.postTime}"
        val now = System.currentTimeMillis()
        if (now - sbn.postTime > DEDUPE_WINDOW_MS) return false
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val last = prefs.getString(KEY_LAST_KEY, null)
        prefs.edit().putString(KEY_LAST_KEY, key).apply()
        return last == key
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "G1NotifMirror"
        const val PREFS = "notification_mirror"
        const val KEY_ENABLED = "mirror_enabled"
        const val KEY_LAST_KEY = "last_key"
        const val DEFAULT_ENABLED = true
        const val DEDUPE_WINDOW_MS = 1_500L
    }
}

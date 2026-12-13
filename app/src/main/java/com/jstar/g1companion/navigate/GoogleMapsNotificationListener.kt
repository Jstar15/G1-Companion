package com.jstar.g1companion.navigate

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shared in-process bus delivering live parsed Google Maps navigation cues
 * from GoogleMapsNotificationListener to NavigateViewModel / G1DisplayManager.
 */
object GoogleMapsNavBus {
    private val _currentCue = MutableStateFlow<NavigationCue?>(null)
    val currentCue: StateFlow<NavigationCue?> = _currentCue.asStateFlow()

    private val _isListenerConnected = MutableStateFlow(false)
    val isListenerConnected: StateFlow<Boolean> = _isListenerConnected.asStateFlow()

    private val _destinationName = MutableStateFlow<String?>(null)
    val destinationName: StateFlow<String?> = _destinationName.asStateFlow()

    fun publishCue(cue: NavigationCue?) {
        _currentCue.value = cue
    }

    fun publishDestination(name: String?) {
        _destinationName.value = name?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun setListenerConnected(connected: Boolean) {
        _isListenerConnected.value = connected
    }

    fun isNotificationAccessEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        val flat = ComponentName(context, GoogleMapsNotificationListener::class.java).flattenToString()
        return enabled.contains(flat)
    }

    fun openNotificationAccessSettings(context: Context) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

class GoogleMapsNotificationListener : NotificationListenerService() {

    companion object {
        private const val TAG = "GoogleMapsNavListener"
        private const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        GoogleMapsNavBus.setListenerConnected(true)
        Log.i(TAG, "Notification listener connected")
        // Seed immediately if Google Maps is already actively navigating
        try {
            activeNotifications
                ?.firstOrNull { it.packageName == GOOGLE_MAPS_PACKAGE && it.isOngoing }
                ?.let { processNotification(it) }
        } catch (e: Exception) {
            Log.w(TAG, "Could not inspect active notifications on bind", e)
        }
    }

    override fun onListenerDisconnected() {
        GoogleMapsNavBus.setListenerConnected(false)
        GoogleMapsNavBus.publishCue(null)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName != GOOGLE_MAPS_PACKAGE) return
        processNotification(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName != GOOGLE_MAPS_PACKAGE) return
        // Channel names are not stable ("foreground", "Navigation", "maps_nav_ongoing", ...), so
        // matching on "foreground" left the HUD stuck on the last cue when navigation ended on a
        // build that names its channel differently. Any removal is a candidate; only a still-ongoing
        // Maps notification keeps the cue alive.
        val stillNavigating = try {
            activeNotifications?.any {
                it.packageName == GOOGLE_MAPS_PACKAGE && it.isOngoing
            } == true
        } catch (_: Exception) {
            false
        }
        if (!stillNavigating) {
            Log.i(TAG, "Google Maps navigation ended")
            GoogleMapsNavBus.publishCue(null)
        }
    }

    private fun processNotification(sbn: StatusBarNotification) {
        val notification = sbn.notification ?: return
        val extras = notification.extras

        var title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: extras?.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()
        var text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.joinToString(" · ") { it.toString() }

        // Fallback: modern Google Maps often renders turn info inside custom RemoteViews
        if (title.isNullOrBlank() && text.isNullOrBlank()) {
            val rvTexts = extractRemoteViewsTexts(notification.bigContentView ?: notification.contentView)
            if (rvTexts.isNotEmpty()) {
                title = rvTexts.getOrNull(0)
                text = rvTexts.drop(1).joinToString(" · ")
            }
        }

        Log.d(
            TAG,
            "Maps notif (ongoing=${sbn.isOngoing}, ch=${notification.channelId}): " +
                "title='$title' text='$text' sub='$subText' big='$bigText'"
        )

        val cue = GoogleMapsNotificationParser.parse(title, text, subText, bigText)
        if (cue != null) {
            Log.i(TAG, "Parsed Nav cue: ${cue.turnIcon} ${cue.distanceValue}${cue.distanceUnit} -> ${cue.streetName} (${cue.etaText} / ${cue.remainingDistanceText})")
            GoogleMapsNavBus.publishCue(cue)
        }
    }

    private fun extractRemoteViewsTexts(remoteViews: RemoteViews?): List<String> {
        if (remoteViews == null) return emptyList()
        return try {
            val container = FrameLayout(applicationContext)
            val inflated = remoteViews.apply(applicationContext, container)
            val texts = mutableListOf<String>()
            collectTextViews(inflated, texts)
            texts.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to inflate RemoteViews", e)
            emptyList()
        }
    }

    private fun collectTextViews(view: View, out: MutableList<String>) {
        if (view is TextView) {
            val t = view.text?.toString()?.trim()
            if (!t.isNullOrEmpty()) out.add(t)
        } else if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectTextViews(view.getChildAt(i), out)
            }
        }
    }
}

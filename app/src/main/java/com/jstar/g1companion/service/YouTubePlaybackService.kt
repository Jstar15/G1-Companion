package com.jstar.g1companion.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.jstar.g1companion.MainActivity

/**
 * Keeps YouTube timestamped caption streaming alive to the G1 glasses when the phone screen is
 * locked in the user's pocket (mirrors [NavigationForegroundService]).
 */
class YouTubePlaybackService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val title = intent?.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
            ?: "Streaming YouTube transcript to G1 glasses"
        promoteToForeground(title)
        acquireWakeLock()
        return START_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun promoteToForeground(subtitle: String) {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "G1 YouTube Reader",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps YouTube caption streaming running to G1 glasses when locked"
            }
            manager?.createNotificationChannel(channel)
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("G1 YouTube Reader")
            .setContentText(subtitle)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(PowerManager::class.java) ?: return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "G1Companion:YouTubeReader").apply {
                setReferenceCounted(false)
                // Safety ceiling of 8 hours (covers full audiobooks without draining forever).
                acquire(8 * 60 * 60 * 1000L)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not acquire YouTube playback wake lock: ${e.message}")
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        } finally {
            wakeLock = null
        }
    }

    companion object {
        private const val TAG = "YouTubePlaybackService"
        private const val CHANNEL_ID = "G1YouTubeReaderChannel"
        private const val NOTIFICATION_ID = 104
        private const val ACTION_START = "com.jstar.g1companion.YOUTUBE_START"
        private const val ACTION_STOP = "com.jstar.g1companion.YOUTUBE_STOP"
        private const val EXTRA_TITLE = "title"

        fun start(context: Context, title: String?) {
            val intent = Intent(context, YouTubePlaybackService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, title.orEmpty())
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to start YouTubePlaybackService: ${e.message}")
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, YouTubePlaybackService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Failed to stop YouTubePlaybackService: ${e.message}")
            }
        }
    }
}

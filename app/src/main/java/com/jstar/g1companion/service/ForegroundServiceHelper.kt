package com.jstar.g1companion.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * Foreground-service promotion shared by the two microphone services.
 *
 * Both copies declared the same manifest types but only one passed the microphone bit, so on
 * Android 14+ a recording service could be promoted without permission to record.
 */
object ForegroundServiceHelper {
    private const val TAG = "ForegroundServiceHelper"

    /** Promotes [service] to the foreground. Returns true when the promotion succeeded. */
    fun promote(
        service: Service,
        channelId: String,
        channelName: String,
        notificationId: Int,
        title: String,
        text: String
    ): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                channelName,
                NotificationManager.IMPORTANCE_LOW
            )
            service.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(service, channelId)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

        return try {
            // The three-argument startForeground() overload (with a foregroundServiceType) is API 29
            // for CONNECTED_DEVICE but the MICROPHONE type only exists from API 30 (R). Passing the
            // microphone bit on Q/29 throws IllegalArgumentException, so branch on R, not Q.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                service.startForeground(
                    notificationId,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                service.startForeground(notificationId, notification)
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to promote to foreground", e)
            false
        }
    }

    /** Drops the foreground state. */
    fun demote(service: Service) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            service.stopForeground(true)
        }
    }
}

package com.jstar.g1companion.utils

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log

/**
 * Launches the system screens that decide whether the app survives in the background.
 *
 * Non-Pixel OEMs (Samsung, Xiaomi, OnePlus) kill foreground BLE/microphone services unless the user
 * exempts the app from battery optimisation, and the glasses then disconnect mid-session with no
 * explanation. Every launch is best-effort: a device without the screen must not crash the settings
 * page, so each step is wrapped and reports whether it actually opened.
 */
object SystemSettingsLauncher {
    private const val TAG = "SystemSettingsLauncher"

    /**
     * Opens the battery-optimisation screen for this app.
     *
     * Prefers the app-specific request screen (needs `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` in the
     * manifest on some OEMs, so it is attempted first and falls back), then the global ignore list,
     * then the app's details page.
     */
    fun openBatteryOptimization(context: Context): Boolean {
        val packageUri = Uri.fromParts("package", context.packageName, null)
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                add(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = packageUri
                    }
                )
                add(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
            add(appDetailsIntent(context))
        }
        return launchFirst(context, candidates)
    }

    /** Opens this app's system "App info" page, the fallback when a specialised screen is missing. */
    fun openAppDetails(context: Context): Boolean =
        launchFirst(context, listOf(appDetailsIntent(context)))

    private fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }

    private fun launchFirst(context: Context, candidates: List<Intent>): Boolean {
        for (intent in candidates) {
            val opened = runCatching {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrElse { error ->
                Log.w(TAG, "Could not open ${intent.action}: ${error.message}")
                false
            }
            if (opened) return true
        }
        Log.w(TAG, "No system screen available for ${context.packageName}")
        return false
    }
}

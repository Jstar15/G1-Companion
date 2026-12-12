package com.example.fahrplan.dashboard

import android.content.Context

/** Which widget the lens dashboard shows next to the status column (Stocks intentionally absent). */
enum class DashboardWidget(val label: String, val wireIndex: Int) {
    QUICK_NOTE("QuickNote", 1),
    NEWS("News", 2),
    MAP("Map", 3)
}

/** Layout of the lens dashboard. */
enum class DashboardDisplayMode(val label: String) {
    FULL("Full"),
    DUAL("Dual"),
    MINIMAL("Minimal")
}

/**
 * Dashboard customisation mirroring the reference Dashboard tile: layout mode, the selected widget,
 * and the notification-panel flags sent in the `04 01 00` settings blob.
 */
data class DashboardConfig(
    val mode: DashboardDisplayMode = DashboardDisplayMode.FULL,
    val widget: DashboardWidget = DashboardWidget.QUICK_NOTE,
    val calendar: Boolean = false,
    val calls: Boolean = true,
    val messages: Boolean = true,
    val mail: Boolean = true
) {
    fun toJson(): String = buildString {
        append('{')
        append("\"calendar_enable\":").append(calendar)
        append(",\"call_enable\":").append(calls)
        append(",\"msg_enable\":").append(messages)
        append(",\"ios_mail_enable\":").append(mail)
        append('}')
    }
}

class DashboardPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("dashboard_settings", Context.MODE_PRIVATE)

    fun load(): DashboardConfig = DashboardConfig(
        mode = runCatching {
            DashboardDisplayMode.valueOf(
                prefs.getString("mode", DashboardDisplayMode.FULL.name)!!
            )
        }.getOrDefault(DashboardDisplayMode.FULL),
        widget = runCatching {
            DashboardWidget.valueOf(prefs.getString("widget", DashboardWidget.QUICK_NOTE.name)!!)
        }.getOrDefault(DashboardWidget.QUICK_NOTE),
        calendar = prefs.getBoolean("calendar", false),
        calls = prefs.getBoolean("calls", true),
        messages = prefs.getBoolean("messages", true),
        mail = prefs.getBoolean("mail", true)
    )

    fun save(config: DashboardConfig) {
        prefs.edit()
            .putString("mode", config.mode.name)
            .putString("widget", config.widget.name)
            .putBoolean("calendar", config.calendar)
            .putBoolean("calls", config.calls)
            .putBoolean("messages", config.messages)
            .putBoolean("mail", config.mail)
            .apply()
    }
}

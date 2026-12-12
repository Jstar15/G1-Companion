package com.example.fahrplan.dashboard

import android.content.Context

/** Which widget the lens dashboard shows next to the status column (Stocks intentionally absent). */
enum class DashboardWidget(val label: String, val wireIndex: Int, val wireName: String) {
    QUICK_NOTE("QuickNote", 1, "quick_note"),
    NEWS("News", 4, "news"),
    MAP("Map", 3, "map")
}

/** Layout of the lens dashboard. */
enum class DashboardDisplayMode(val label: String, val wireName: String) {
    FULL("Full", "full"),
    DUAL("Dual", "dual"),
    MINIMAL("Minimal", "minimal")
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
        // Keys recovered from the APK: these are what actually move the lens between
        // Full / Dual / Minimal and pick the main widget beside the status column.
        append(",\"dashboard_combine_mode\":\"").append(mode.wireName).append('"')
        append(",\"dashboard_main_widget_mode\":\"").append(widget.wireName).append('"')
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
        calendar = false, // calendar panel stays off: we have no phone calendar feed to fill it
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

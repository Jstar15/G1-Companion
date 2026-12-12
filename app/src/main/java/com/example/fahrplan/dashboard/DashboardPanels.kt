package com.example.fahrplan.dashboard

import android.content.Context

/**
 * Lens dashboard panels, matching the flags the shipped app sends to the glasses in its 0x04
 * settings blob (`{"calendar_enable":false,"call_enable":…,"msg_enable":…,"ios_mail_enable":…}`,
 * key names recovered from the APK).
 */
data class DashboardPanels(
    val calendar: Boolean = false,
    val calls: Boolean = true,
    val messages: Boolean = true,
    val mail: Boolean = true
) {
    /** The exact JSON the glasses expect for the settings blob. */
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

    fun load(): DashboardPanels = DashboardPanels(
        calendar = prefs.getBoolean("calendar", false),
        calls = prefs.getBoolean("calls", true),
        messages = prefs.getBoolean("messages", true),
        mail = prefs.getBoolean("mail", true)
    )

    fun save(panels: DashboardPanels) {
        prefs.edit()
            .putBoolean("calendar", panels.calendar)
            .putBoolean("calls", panels.calls)
            .putBoolean("messages", panels.messages)
            .putBoolean("mail", panels.mail)
            .apply()
    }
}

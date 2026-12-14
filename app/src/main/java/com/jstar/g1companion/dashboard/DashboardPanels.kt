package com.jstar.g1companion.dashboard

import android.content.Context

/**
 * Display mode of the lens dashboard. Widget panels are deliberately not supported: the firmware
 * paints them from a proprietary `06 bd` raster we could not recover (see MIGRATION_STATE.md,
 * "Widget research log"), so only the layout itself is configurable.
 */
enum class DashboardDisplayMode(val label: String, val wireName: String) {
    FULL("Full", "full"),
    DUAL("Dual", "dual"),
    MINIMAL("Minimal", "minimal")
}

/**
 * Dashboard configuration: the layout mode plus the notification-panel flags that go to the lens in
 * the `04 01 00` settings blob.
 */
data class DashboardConfig(
    val mode: DashboardDisplayMode = DashboardDisplayMode.FULL,
    val calendar: Boolean = false,
    val calls: Boolean = true,
    val messages: Boolean = true,
    val mail: Boolean = true,
    val newsEnabled: Boolean = false,
    val newsSource: NewsFeedSource = NewsFeedSource.MIX
) {
    fun toJson(): String = buildString {
        append('{')
        append("\"calendar_enable\":").append(calendar)
        append(",\"call_enable\":").append(calls)
        append(",\"msg_enable\":").append(messages)
        append(",\"ios_mail_enable\":").append(mail)
        append(",\"dashboard_combine_mode\":\"").append(mode.wireName).append('"')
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
        // Calendar stays off: we have no phone calendar feed to fill that panel.
        calendar = false,
        calls = prefs.getBoolean("calls", true),
        messages = prefs.getBoolean("messages", true),
        mail = prefs.getBoolean("mail", true),
        newsEnabled = prefs.getBoolean("news_enabled", false),
        newsSource = runCatching {
            NewsFeedSource.valueOf(
                prefs.getString("news_source", NewsFeedSource.MIX.name)!!
            )
        }.getOrDefault(NewsFeedSource.MIX)
    )

    fun save(config: DashboardConfig) {
        prefs.edit()
            .putString("mode", config.mode.name)
            .putBoolean("calls", config.calls)
            .putBoolean("messages", config.messages)
            .putBoolean("mail", config.mail)
            .putBoolean("news_enabled", config.newsEnabled)
            .putString("news_source", config.newsSource.name)
            .apply()
    }
}

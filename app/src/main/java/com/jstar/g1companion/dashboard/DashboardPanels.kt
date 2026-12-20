package com.jstar.g1companion.dashboard

import android.content.Context

/**
 * Display mode of the lens dashboard (`06 07 00 <seq> 06 <wireCode> 02`).
 *
 * Explicit [wireCode] preserves Minimal (`0x02`) on the wire now that the redundant Dual (`0x01`)
 * mode has been removed. Any previously saved `"DUAL"` preference safely falls back to [FULL].
 */
enum class DashboardDisplayMode(val label: String, val wireName: String, val wireCode: Byte) {
    FULL("Full", "full", 0x00),
    MINIMAL("Minimal", "minimal", 0x02)
}

/**
 * Widget shown on look-up beside the firmware status panel:
 * - [QUICK_NOTE]: default firmware Quick Note slot (no override).
 * - [NEWS]: live rotating headlines written into `0x1E` Quick Note slot 1.
 * - [MAP]: live heading-up GPS mini-map glance from Navigate on look-up.
 */
enum class DashboardWidget(val label: String) {
    WEATHER("Weather"),
    NEWS("News"),
    STOCKS("Stocks")
}

/** How often the News widget automatically rotates to the next headline while connected. */
enum class NewsRotationInterval(val label: String, val seconds: Int) {
    LOOK_UP_ONLY("On look-up only", 0),
    SEC_10("Every 10s", 10),
    SEC_30("Every 30s", 30),
    MIN_1("Every 1 min", 60),
    MIN_5("Every 5 min", 300)
}

enum class DashboardTempUnit(val label: String, val useFahrenheit: Boolean) {
    CELSIUS("Celsius (°C)", false),
    FAHRENHEIT("Fahrenheit (°F)", true)
}

enum class DashboardTimeFormat(val label: String) {
    AUTO("System default"),
    HOUR_24("24-hour"),
    HOUR_12("12-hour");

    fun use12Hour(context: Context): Boolean = when (this) {
        AUTO -> !android.text.format.DateFormat.is24HourFormat(context)
        HOUR_24 -> false
        HOUR_12 -> true
    }
}

/**
 * Dashboard configuration: the layout mode, notification-panel flags (`04 01 00`), and the
 * active widget configuration.
 */
data class DashboardConfig(
    val mode: DashboardDisplayMode = DashboardDisplayMode.FULL,
    val calendar: Boolean = false,
    val calls: Boolean = true,
    val messages: Boolean = true,
    val mail: Boolean = true,
    val widget: DashboardWidget = DashboardWidget.WEATHER,
    val newsSource: NewsFeedSource = NewsFeedSource.MIX,
    val newsRotation: NewsRotationInterval = NewsRotationInterval.LOOK_UP_ONLY,
    val stockWatchlist: StockWatchlist = StockWatchlist.MIX,
    val tempUnit: DashboardTempUnit = DashboardTempUnit.CELSIUS,
    val timeFormat: DashboardTimeFormat = DashboardTimeFormat.AUTO
) {
    val weatherEnabled: Boolean get() = widget == DashboardWidget.WEATHER
    val newsEnabled: Boolean get() = widget == DashboardWidget.NEWS
    val stocksEnabled: Boolean get() = widget == DashboardWidget.STOCKS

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

    fun load(): DashboardConfig {
        val savedWidget = prefs.getString("widget", null)
        val widget = if (savedWidget != null) {
            runCatching { DashboardWidget.valueOf(savedWidget) }.getOrDefault(DashboardWidget.WEATHER)
        } else if (prefs.getBoolean("news_enabled", false)) {
            DashboardWidget.NEWS
        } else {
            DashboardWidget.WEATHER
        }
        return DashboardConfig(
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
            widget = widget,
            newsSource = runCatching {
                NewsFeedSource.valueOf(
                    prefs.getString("news_source", NewsFeedSource.MIX.name)!!
                )
            }.getOrDefault(NewsFeedSource.MIX),
            newsRotation = runCatching {
                NewsRotationInterval.valueOf(
                    prefs.getString("news_rotation", NewsRotationInterval.LOOK_UP_ONLY.name)!!
                )
            }.getOrDefault(NewsRotationInterval.LOOK_UP_ONLY),
            stockWatchlist = runCatching {
                StockWatchlist.valueOf(
                    prefs.getString("stock_watchlist", StockWatchlist.MIX.name)!!
                )
            }.getOrDefault(StockWatchlist.MIX),
            tempUnit = runCatching {
                DashboardTempUnit.valueOf(
                    prefs.getString("temp_unit", DashboardTempUnit.CELSIUS.name)!!
                )
            }.getOrDefault(DashboardTempUnit.CELSIUS),
            timeFormat = runCatching {
                DashboardTimeFormat.valueOf(
                    prefs.getString("time_format", DashboardTimeFormat.AUTO.name)!!
                )
            }.getOrDefault(DashboardTimeFormat.AUTO)
        )
    }

    fun save(config: DashboardConfig) {
        prefs.edit()
            .putString("mode", config.mode.name)
            .putBoolean("calls", config.calls)
            .putBoolean("messages", config.messages)
            .putBoolean("mail", config.mail)
            .putString("widget", config.widget.name)
            .putBoolean("news_enabled", config.newsEnabled)
            .putString("news_source", config.newsSource.name)
            .putString("news_rotation", config.newsRotation.name)
            .putString("stock_watchlist", config.stockWatchlist.name)
            .putString("temp_unit", config.tempUnit.name)
            .putString("time_format", config.timeFormat.name)
            .apply()
    }
}

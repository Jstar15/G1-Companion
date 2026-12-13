package com.jstar.g1companion.notification

/**
 * The five notification buckets the reference app filters on. Android's `Notification.category`
 * strings are mapped onto them; anything without a matching category counts as a general app alert.
 */
enum class NotificationCategoryBucket(val wire: String, val label: String, val icon: String) {
    CALENDAR("event", "Calendar", "icon_calendar"),
    CALL("call", "Call", "icon_call"),
    MESSAGE("msg", "Messages", "icon_message"),
    EMAIL("email", "Mail", "icon_mail"),
    APPS("apps", "Apps", "icon_application");

    companion object {
        /** Maps a raw Android category (e.g. `msg`, `event`) onto a bucket. */
        fun fromCategory(category: String?): NotificationCategoryBucket = when (category) {
            "event" -> CALENDAR
            "call", "missed_call" -> CALL
            "msg", "social" -> MESSAGE
            "email" -> EMAIL
            else -> APPS
        }

        val allWireValues: Set<String> = entries.map { it.wire }.toSet()
    }
}

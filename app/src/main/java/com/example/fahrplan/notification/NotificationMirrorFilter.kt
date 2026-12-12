package com.example.fahrplan.notification

/**
 * Pure decision rules for mirroring a posted notification to the glasses.
 *
 * Kept free of Android types so the behaviour is testable: what gets skipped, and why, is the part
 * that decides whether the lens is useful or noisy.
 */
object NotificationMirrorFilter {

    /** Categories that carry no readable content for the lens. */
    private val SKIPPED_CATEGORIES = setOf(
        "android.intent.category.MEDIA_TRANSPORT_CONTROLS",
        "android.intent.category.PROGRESS",
        "android.intent.category.SERVICE",
        "android.intent.category.SYSTEM"
    )

    fun shouldMirror(
        packageName: String,
        ownPackage: String,
        isEnabled: Boolean,
        isOngoing: Boolean,
        notificationCategory: String?,
        title: String,
        body: String,
        recentlyMirrored: Boolean,
        isBlocked: Boolean = false,
        disabledCategories: Set<String> = emptySet()
    ): Boolean {
        if (!isEnabled) return false
        if (isBlocked) return false
        // Category-level filter: Calendar / Call / Messages / Mail / Apps (reference Notification Filter).
        if (NotificationCategoryBucket.fromCategory(notificationCategory).wire in disabledCategories) {
            return false
        }
        if (packageName == ownPackage) return false
        if (isOngoing) return false
        if (notificationCategory != null && notificationCategory in SKIPPED_CATEGORIES) return false
        if (recentlyMirrored) return false
        // A notification with neither title nor body has nothing to show.
        if (title.isBlank() && body.isBlank()) return false
        return true
    }
}

package com.example.fahrplan.notification

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rules deciding which phone notifications reach the glasses. */
class NotificationMirrorFilterTest {

    private fun should(
        pkg: String = "com.whatsapp",
        enabled: Boolean = true,
        ongoing: Boolean = false,
        category: String? = null,
        title: String = "Alice",
        body: String = "See you at 6",
        recent: Boolean = false
    ) = NotificationMirrorFilter.shouldMirror(
        packageName = pkg,
        ownPackage = "com.example.fahrplan",
        isEnabled = enabled,
        isOngoing = ongoing,
        notificationCategory = category,
        title = title,
        body = body,
        recentlyMirrored = recent
    )

    @Test
    fun `normal notifications are mirrored`() {
        assertTrue(should())
    }

    @Test
    fun `disabled toggle blocks everything`() {
        assertFalse(should(enabled = false))
    }

    @Test
    fun `our own notifications never loop back`() {
        assertFalse(should(pkg = "com.example.fahrplan"))
    }

    @Test
    fun `ongoing and progress notifications are skipped`() {
        assertFalse(should(ongoing = true))
        assertFalse(should(category = "android.intent.category.PROGRESS"))
        assertFalse(should(category = "android.intent.category.MEDIA_TRANSPORT_CONTROLS"))
    }

    @Test
    fun `duplicates and empty notifications are skipped`() {
        assertFalse(should(recent = true))
        assertFalse(should(title = "", body = ""))
    }

    @Test
    fun `blocked apps are skipped`() {
        val blocked = NotificationMirrorFilter.shouldMirror(
            packageName = "com.whatsapp",
            ownPackage = "com.example.fahrplan",
            isEnabled = true,
            isOngoing = false,
            notificationCategory = null,
            title = "Alice",
            body = "See you at 6",
            recentlyMirrored = false,
            isBlocked = true
        )
        assertFalse(blocked)
    }
}

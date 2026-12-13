package com.jstar.g1companion.notification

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
        ownPackage = "com.jstar.g1companion",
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
        assertFalse(should(pkg = "com.jstar.g1companion"))
    }

    @Test
    fun `ongoing and progress notifications are skipped`() {
        assertFalse(should(ongoing = true))
        // Real Notification.CATEGORY_* values, not fabricated android.intent.category.* strings.
        assertFalse(should(category = "progress"))
        assertFalse(should(category = "transport"))
    }

    @Test
    fun `service and system categories are skipped`() {
        assertFalse(should(category = "service"))
        assertFalse(should(category = "sys"))
    }

    @Test
    fun `content categories are still mirrored`() {
        assertTrue(should(category = "msg"))
        assertTrue(should(category = "email"))
        assertTrue(should(category = "call"))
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
            ownPackage = "com.jstar.g1companion",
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

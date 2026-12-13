package com.jstar.g1companion.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationCategoryFilterTest {

    @Test
    fun `android categories map onto the five reference buckets`() {
        assertEquals(NotificationCategoryBucket.CALENDAR, NotificationCategoryBucket.fromCategory("event"))
        assertEquals(NotificationCategoryBucket.CALL, NotificationCategoryBucket.fromCategory("call"))
        assertEquals(NotificationCategoryBucket.CALL, NotificationCategoryBucket.fromCategory("missed_call"))
        assertEquals(NotificationCategoryBucket.MESSAGE, NotificationCategoryBucket.fromCategory("msg"))
        assertEquals(NotificationCategoryBucket.EMAIL, NotificationCategoryBucket.fromCategory("email"))
        assertEquals(NotificationCategoryBucket.APPS, NotificationCategoryBucket.fromCategory(null))
        assertEquals(NotificationCategoryBucket.APPS, NotificationCategoryBucket.fromCategory("progress"))
    }

    @Test
    fun `disabled category is skipped`() {
        val mirrored = NotificationMirrorFilter.shouldMirror(
            packageName = "com.google.android.calendar",
            ownPackage = "com.jstar.g1companion",
            isEnabled = true,
            isOngoing = false,
            notificationCategory = "event",
            title = "Standup",
            body = "in 10 minutes",
            recentlyMirrored = false,
            disabledCategories = setOf(NotificationCategoryBucket.CALENDAR.wire)
        )
        assertFalse(mirrored)
    }

    @Test
    fun `enabled categories still mirror`() {
        val mirrored = NotificationMirrorFilter.shouldMirror(
            packageName = "com.google.android.calendar",
            ownPackage = "com.jstar.g1companion",
            isEnabled = true,
            isOngoing = false,
            notificationCategory = "event",
            title = "Standup",
            body = "in 10 minutes",
            recentlyMirrored = false,
            disabledCategories = setOf(NotificationCategoryBucket.EMAIL.wire)
        )
        assertTrue(mirrored)
    }
}

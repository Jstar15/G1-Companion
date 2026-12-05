package com.example.fahrplan.navigate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationMotionFilterTest {

    @Test
    fun rejectsNoisyIndoorGpsBounce() {
        val filter = NavigationMotionFilter()
        val origin = GeoPoint(52.9850, -1.1500)
        val first = filter.onGpsFix(origin, accuracyMeters = 10f, speedMps = 0f, bearingDegrees = null, nowMs = 1_000L)
        assertNotNull(first)
        assertTrue(first!!.shouldRedraw)

        // Low-accuracy indoor spike (50m accuracy) -> rejected completely
        val spike = filter.onGpsFix(GeoPoint(52.9854, -1.1500), accuracyMeters = 50f, speedMps = 0f, bearingDegrees = null, nowMs = 3_000L)
        assertNull(spike)

        // Small 2m drift -> accepted without triggering redraw
        val drift = filter.onGpsFix(GeoPoint(52.98502, -1.1500), accuracyMeters = 8f, speedMps = 0f, bearingDegrees = null, nowMs = 5_000L)
        assertNotNull(drift)
        assertFalse(drift!!.shouldRedraw)
    }

    @Test
    fun ignoresBriefGlanceButRotatesOnSustainedTurn() {
        val filter = NavigationMotionFilter(headingDeadbandDeg = 28f, sustainedTurnHoldMs = 1_200L, minRedrawIntervalMs = 1_500L)
        filter.onGpsFix(GeoPoint(52.9850, -1.1500), accuracyMeters = 8f, speedMps = 0f, bearingDegrees = null, nowMs = 1_000L)

        // Quick glance 45 deg right for 400ms -> ignored
        assertNull(filter.onCompassHeading(45f, nowMs = 2_000L))
        assertNull(filter.onCompassHeading(45f, nowMs = 2_400L))
        // Look back straight -> cancels pending turn
        assertNull(filter.onCompassHeading(5f, nowMs = 2_600L))

        // Deliberate sustained 90 deg turn held > 1.2s -> rotates cleanly
        assertNull(filter.onCompassHeading(90f, nowMs = 3_000L))
        val turned = filter.onCompassHeading(92f, nowMs = 4_400L)
        assertNotNull(turned)
        assertTrue(turned!!.shouldRedraw)
        assertEquals(92f, turned.headingDegrees, 0.5f)
    }

    @Test
    fun locksHeadingToGpsBearingWhileMovingAndIgnoresCompass() {
        val filter = NavigationMotionFilter()
        filter.onGpsFix(GeoPoint(52.9850, -1.1500), accuracyMeters = 8f, speedMps = 2.0f, bearingDegrees = 180f, nowMs = 1_000L)

        // Compass spins while phone is in pocket -> ignored because user is moving
        assertNull(filter.onCompassHeading(270f, nowMs = 2_500L))
        assertNull(filter.onCompassHeading(270f, nowMs = 4_500L))
    }
}

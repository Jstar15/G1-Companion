package com.jstar.g1companion.navigate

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

    @Test
    fun simulatedWalkAdvancesSmoothlyAndSnapsOntoRoadWithoutGettingStuck() {
        val filter = NavigationMotionFilter()
        val roadStart = GeoPoint(52.9500, -1.1500)
        val roadEnd = GeoPoint(52.9512, -1.1500) // ~133m due North
        val route = listOf(roadStart, roadEnd)

        var redraws = 0
        var lastLat = roadStart.lat
        var now = 1_000L

        // Simulate 15 walking steps (~9m/step at 1.2 m/s) with ±5m sideways GPS jitter
        for (step in 0..14) {
            val trueLat = roadStart.lat + (roadEnd.lat - roadStart.lat) * (step / 14.0)
            val sidewaysJitterLon = if (step % 2 == 0) 0.00007 else -0.00007 // ~4.7m east/west
            val state = filter.onGpsFix(
                rawPos = GeoPoint(trueLat, -1.1500 + sidewaysJitterLon),
                accuracyMeters = 18f,
                speedMps = 1.2f,
                bearingDegrees = 0f,
                nowMs = now,
                routePoints = route
            )
            assertNotNull(state)
            // Must stay snapped directly onto the road centerline (-1.1500)!
            assertEquals(-1.1500, state!!.position.lon, 0.00001)
            if (state.shouldRedraw) {
                redraws++
                assertTrue("Walk must progress forward, never get stuck", state.position.lat >= lastLat)
                lastLat = state.position.lat
            }
            now += 2_000L
        }

        // Must have progressed smoothly across the 133m walk (at least 8 smooth updates, never stuck)
        assertTrue("Expected >= 8 smooth walk redraws, got $redraws", redraws >= 8)
        assertTrue("Expected final position near roadEnd", GeoMath.distanceMeters(GeoPoint(lastLat, -1.1500), roadEnd) < 15.0)
    }

    @Test
    fun stationaryWithCompassTurnsStillAdvancesWhenUserStartsWalkingWithZeroSpeed() {
        val filter = NavigationMotionFilter()
        val origin = GeoPoint(52.9500, -1.1500)
        filter.onGpsFix(origin, accuracyMeters = 10f, speedMps = 0f, bearingDegrees = null, nowMs = 1_000L)

        // Small <8m drift near origin -> no redraw
        val smallDrift = filter.onGpsFix(GeoPoint(52.95004, -1.1500), accuracyMeters = 10f, speedMps = 0f, bearingDegrees = null, nowMs = 3_000L)
        assertFalse(smallDrift!!.shouldRedraw)

        // Now user walks 25m North even though Android reported speed=0f (indoor/network provider)
        val walked = filter.onGpsFix(GeoPoint(52.95023, -1.1500), accuracyMeters = 12f, speedMps = 0f, bearingDegrees = null, nowMs = 6_000L)
        assertNotNull(walked)
        assertTrue("Walking 25m with speed=0 must still trigger map advance", walked!!.shouldRedraw)
    }

    @Test
    fun forwardRouteBearingNeverFlipsBackwardsAfterPassingStart() {
        val route = listOf(
            GeoPoint(52.9500, -1.1500),
            GeoPoint(52.9505, -1.1500), // 55m North
            GeoPoint(52.9510, -1.1500)  // 111m North
        )
        // User has walked 60m North (past route[0] by 60m!)
        val midPos = GeoPoint(52.95055, -1.1500)
        val fwd = NavigationMotionFilter.computeRouteForwardBearing(midPos, route, lookAheadMeters = 25.0)
        assertNotNull(fwd)
        // Must still point North (~0 deg), NEVER 180 deg back toward route[0]!
        assertTrue("Forward bearing should be ~0 deg (North), got $fwd", NavigationMotionFilter.shortestAngleDelta(fwd!!, 0f) < 5f)
    }

    @Test
    fun negativeHeadingsAreMeasuredInsteadOfTreatedAsMissing() {
        // A west-south-west bearing arrives as about -120 degrees. The old `b < -100f` sentinel
        // reported a full 180 degree turn for any negative heading below -100.
        val delta = NavigationMotionFilter.shortestAngleDelta(-120f, 0f)
        assertTrue("Expected ~120 deg, got $delta", kotlin.math.abs(delta - 120f) < 1f)

        // +240 is the same bearing as -120.
        assertEquals(delta, NavigationMotionFilter.shortestAngleDelta(240f, 0f), 0.5f)
    }

    @Test
    fun missingHeadingStillReportsAFullTurn() {
        assertEquals(180f, NavigationMotionFilter.shortestAngleDelta(Float.NaN, 90f), 0.01f)
        assertEquals(180f, NavigationMotionFilter.shortestAngleDelta(90f, Float.NaN), 0.01f)
    }

    @Test
    fun geoOffsetStaysFiniteAtThePoles() {
        val projected = GeoMath.offset(GeoPoint(89.9999, 0.0), bearingDeg = 0f, meters = 5_000.0)
        assertTrue(projected.lat.isFinite())
        assertTrue(projected.lon.isFinite())
        assertTrue(projected.lat <= 90.0)
    }

    // ---- Round 2 / R2.14: the "nothing rendered yet" sentinel is NaN, not -999f ---------------

    @Test
    fun theFirstFrameAfterConstructionAlwaysRedraws() {
        // lastRenderedHeading starts as NaN ("unknown"), which shortestAngleDelta treats as a full
        // turn, so the very first fix renders even when its heading sits inside the deadband.
        val filter = NavigationMotionFilter(headingDeadbandDeg = 20f, minRedrawIntervalMs = 1_400L)
        val first = filter.onGpsFix(
            rawPos = GeoPoint(52.9850, -1.1500),
            accuracyMeters = 8f,
            speedMps = 2.0f,
            bearingDegrees = 5f,
            nowMs = 1_000L
        )
        assertTrue("first frame must redraw", first!!.shouldRedraw)
    }

    @Test
    fun theFirstFrameAfterResetAlwaysRedraws() {
        val filter = NavigationMotionFilter(headingDeadbandDeg = 20f, minRedrawIntervalMs = 1_400L)
        filter.onGpsFix(
            rawPos = GeoPoint(52.9850, -1.1500),
            accuracyMeters = 8f,
            speedMps = 2.0f,
            bearingDegrees = 5f,
            nowMs = 1_000L
        )
        filter.reset()

        // Same position, same heading: without a reset sentinel this would be suppressed as "no change".
        val afterReset = filter.onGpsFix(
            rawPos = GeoPoint(52.9850, -1.1500),
            accuracyMeters = 8f,
            speedMps = 2.0f,
            bearingDegrees = 5f,
            nowMs = 3_000L
        )
        assertTrue("first frame after reset must redraw", afterReset!!.shouldRedraw)
    }

    @Test
    fun slowWalkingStepUpdatesSmoothlyEveryFewMeters() {
        val filter = NavigationMotionFilter()
        val start = GeoPoint(52.9500, -1.1500)
        val end = GeoPoint(52.9506, -1.1500) // ~66m North
        val route = listOf(start, end)
        var redraws = 0
        var now = 1_000L
        // 12 steps of ~5.5m each at 1.1 m/s with 18m GPS accuracy (previously froze with 8m floor + 0.65 blend)
        for (i in 0..11) {
            val pos = GeoPoint(start.lat + (end.lat - start.lat) * (i / 11.0), start.lon)
            val s = filter.onGpsFix(pos, accuracyMeters = 18f, speedMps = 1.1f, bearingDegrees = 0f, nowMs = now, routePoints = route)
            assertNotNull(s)
            if (s!!.shouldRedraw) redraws++
            now += 2_000L
        }
        assertTrue("Expected >= 8 smooth redraws across 66m slow walk, got $redraws", redraws >= 8)
    }

    @Test
    fun walkingWrongDirectionDetectsOffRouteAndReroutesCleanly() {
        val filter = NavigationMotionFilter()
        val detector = OffRouteDetector(offRouteMeters = 30.0, immediateRerouteMeters = 55.0, confirmFixes = 2, cooldownMs = 7_000L)
        val route = listOf(
            GeoPoint(52.9500, -1.1500),
            GeoPoint(52.9520, -1.1500) // ~222m due North
        )

        var now = 1_000L
        // Walk 20m North along route -> stays on-route, never reroutes
        for (step in 0..3) {
            val pt = GeoPoint(52.9500 + step * 0.00005, -1.1500)
            filter.onGpsFix(pt, accuracyMeters = 8f, speedMps = 1.3f, bearingDegrees = 0f, nowMs = now, routePoints = route)
            assertFalse("On-route step $step must not reroute", detector.shouldReroute(pt, route, now))
            now += 1_500L
        }

        // Single brief GPS spike 35m East -> not enough to trigger reroute yet (needs 2 consecutive fixes)
        val spike = GeoPoint(52.95015, -1.1500 + 0.00052) // ~35m East
        assertFalse("Single 35m spike should wait for confirmation", detector.shouldReroute(spike, route, now))
        now += 1_500L

        // Second consecutive fix 42m East -> confirms off-route and triggers recalculation!
        val off2 = GeoPoint(52.95015, -1.1500 + 0.00063) // ~42m East
        val offState = filter.onGpsFix(off2, accuracyMeters = 8f, speedMps = 1.4f, bearingDegrees = 90f, nowMs = now, routePoints = route)
        assertNotNull(offState)
        // Off-route heading must follow actual walking bearing (~90° East), NOT locked to old North route
        assertTrue(
            "Off-route heading should turn toward East (90 deg), got ${offState!!.headingDegrees}",
            NavigationMotionFilter.shortestAngleDelta(offState.headingDegrees, 90f) < 45f
        )
        assertTrue("2nd off-route fix must trigger reroute", detector.shouldReroute(off2, route, now))

        // Cooldown prevents spamming OSRM immediately after reroute started
        detector.markRerouteStarted(now)
        assertFalse("Cooldown should hold off immediate second reroute", detector.shouldReroute(off2, route, now + 2_000L))
        assertTrue("After cooldown, still-off-route position can reroute again", detector.shouldReroute(off2, route, now + 8_000L))
    }
}

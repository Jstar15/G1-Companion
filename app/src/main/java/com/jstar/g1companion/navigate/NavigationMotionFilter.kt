package com.jstar.g1companion.navigate

import kotlin.math.abs

data class MotionState(
    val position: GeoPoint,
    val headingDegrees: Float,
    val isMoving: Boolean,
    val shouldRedraw: Boolean
)

/**
 * GTA-style GPS + compass motion filter for calm, road-locked mini-map updates:
 * 1. Filters out low-accuracy indoor GPS bounces (> 35m accuracy or < 8m jitter near origin).
 * 2. Optional road-snapping (map-matching) onto the active route polyline within 18m so
 *    sideways GPS drift never makes the map jump off the street.
 * 3. Detects real walking (>= 0.9 m/s OR >= 8m cumulative displacement) so the map never gets stuck.
 * 4. When stationary, ignores brief wrist/hand sway — only rotates when a >= 20 deg turn is
 *    sustained for >= 450 ms, without resetting position displacement tracking.
 */
class NavigationMotionFilter(
    private val maxAccuracyMeters: Float = 35f,
    private val minMoveMeters: Double = 8.0,
    private val movingSpeedThresholdMps: Float = 0.9f,
    private val headingDeadbandDeg: Float = 20f,
    private val sustainedTurnHoldMs: Long = 450L,
    private val minRedrawIntervalMs: Long = 1_400L,
    private val roadSnapMaxMeters: Double = 30.0
) {
    private var filteredPos: GeoPoint? = null
    private var lastRenderedPos: GeoPoint? = null
    private var lockedHeading: Float = 0f
    /**
     * Heading of the last frame that was actually pushed to the glasses.
     *
     * NaN means "nothing rendered yet" and is what [shortestAngleDelta] treats as "unknown"; the old
     * `-999f` sentinel was a magic real-looking heading that only worked by accident.
     */
    private var lastRenderedHeading: Float = Float.NaN
    private var lastRedrawMs: Long = 0L

    private var isCurrentlyMoving: Boolean = false
    private var lastMovingMs: Long = 0L

    // Tracks monotonic forward progress along the active route so GPS bounces never jerk backward
    private var lastRouteIdentity: Int = 0
    private var maxRouteProgressMeters: Double = 0.0

    // Tracks whether a stationary heading turn has been sustained long enough to be intentional
    private var pendingTurnStartMs: Long = 0L
    private var pendingTurnHeading: Float = 0f

    fun reset() {
        filteredPos = null
        lastRenderedPos = null
        lockedHeading = 0f
        lastRenderedHeading = Float.NaN
        lastRedrawMs = 0L
        isCurrentlyMoving = false
        lastMovingMs = 0L
        lastRouteIdentity = 0
        maxRouteProgressMeters = 0.0
        pendingTurnStartMs = 0L
        pendingTurnHeading = 0f
    }

    /** Clears route-specific progress/snap state after a reroute without wiping current GPS fix. */
    fun resetRouteProgress() {
        lastRouteIdentity = 0
        maxRouteProgressMeters = 0.0
        lastRenderedHeading = Float.NaN
    }

    fun onGpsFix(
        rawPos: GeoPoint,
        accuracyMeters: Float,
        speedMps: Float,
        bearingDegrees: Float?,
        nowMs: Long,
        routePoints: List<GeoPoint> = emptyList()
    ): MotionState? {
        val routeId = if (routePoints.size >= 2) {
            routePoints.size * 31 + routePoints.first().hashCode() + routePoints.last().hashCode()
        } else 0
        if (routeId != lastRouteIdentity) {
            lastRouteIdentity = routeId
            maxRouteProgressMeters = 0.0
        }

        val snappedFirst = snapToRoute(rawPos, routePoints, roadSnapMaxMeters)
        // Reject tiny backward GPS bounces (<15m) along the same route so movement glides smoothly
        // forward; if the user genuinely turns around (>15m back), accept and update progress so
        // walking backwards or taking a wrong turn never freezes the map.
        val effectiveRaw = if (snappedFirst != null && filteredPos != null &&
            snappedFirst.progressMeters < maxRouteProgressMeters &&
            (maxRouteProgressMeters - snappedFirst.progressMeters) < 15.0
        ) {
            filteredPos!!
        } else {
            if (snappedFirst != null) {
                if (snappedFirst.progressMeters > maxRouteProgressMeters ||
                    (maxRouteProgressMeters - snappedFirst.progressMeters) >= 15.0
                ) {
                    maxRouteProgressMeters = snappedFirst.progressMeters
                }
            } else {
                // Off-route: clear monotonic progress lock so real position moves freely
                maxRouteProgressMeters = 0.0
            }
            snappedFirst?.point ?: rawPos
        }

        val current = filteredPos
        if (current == null) {
            // Accept first fix even if coarse so initial map renders immediately
            filteredPos = effectiveRaw
            lastRenderedPos = effectiveRaw
            if (bearingDegrees != null && speedMps >= movingSpeedThresholdMps) {
                lockedHeading = normalizeDeg(bearingDegrees)
            } else if (snappedFirst != null) {
                lockedHeading = normalizeDeg(snappedFirst.segmentBearingDeg)
            }
            isCurrentlyMoving = speedMps >= movingSpeedThresholdMps
            if (isCurrentlyMoving) lastMovingMs = nowMs
            lastRenderedHeading = lockedHeading
            lastRedrawMs = nowMs
            return MotionState(effectiveRaw, lockedHeading, isCurrentlyMoving, shouldRedraw = true)
        }

        // Ignore poor-accuracy indoor GPS jumps
        if (accuracyMeters > maxAccuracyMeters) {
            return null
        }

        val movedFromFiltered = GeoMath.distanceMeters(current, effectiveRaw)
        val movedFromRendered = lastRenderedPos?.let { GeoMath.distanceMeters(it, effectiveRaw) } ?: Double.MAX_VALUE
        // Cap jitter floor at 12m so normal 15-30m phone GPS accuracy never freezes walking updates
        val jitterFloor = maxOf(minMoveMeters, (accuracyMeters * 0.35).coerceAtMost(12.0))

        val movingBySpeed = speedMps >= movingSpeedThresholdMps
        val movingByDisplacement = movedFromRendered >= jitterFloor
        val movingNow = movingBySpeed || movingByDisplacement

        if (movingNow) {
            isCurrentlyMoving = true
            lastMovingMs = nowMs
        } else if (nowMs - lastMovingMs > 3_500L) {
            isCurrentlyMoving = false
        }

        if (movedFromFiltered >= jitterFloor || (movingBySpeed && movedFromFiltered >= 2.5)) {
            val alpha = if (movingBySpeed) 0.85 else 0.72
            val blended = GeoPoint(
                lat = current.lat + (effectiveRaw.lat - current.lat) * alpha,
                lon = current.lon + (effectiveRaw.lon - current.lon) * alpha
            )
            filteredPos = snapToRoute(blended, routePoints, roadSnapMaxMeters)?.point ?: blended
        }

        // When actually moving, lock heading smoothly to forward road bearing (if snapped) or GPS travel bearing
        if (movingNow) {
            val routeFwd = if (snappedFirst != null) {
                computeRouteForwardBearing(filteredPos!!, routePoints, lookAheadMeters = 25.0)
            } else null
            val travelBearing = when {
                routeFwd != null -> routeFwd
                bearingDegrees != null && movingBySpeed -> normalizeDeg(bearingDegrees)
                movedFromFiltered >= 3.5 -> GeoMath.bearingDegrees(current, filteredPos!!)
                else -> null
            }
            if (travelBearing != null) {
                lockedHeading = blendAngle(lockedHeading, travelBearing, if (snappedFirst == null) 0.65f else 0.45f)
                pendingTurnStartMs = 0L
            }
        }

        val pos = filteredPos!!
        val distFromRendered = lastRenderedPos?.let { GeoMath.distanceMeters(it, pos) } ?: Double.MAX_VALUE
        val headingDelta = shortestAngleDelta(lockedHeading, lastRenderedHeading)
        // Use a tighter 4.5m redraw step while actively walking/moving so the map glides along the
        // street instead of waiting for 8-12m of blended displacement, while keeping minMoveMeters
        // when stationary so indoor GPS jitter never causes map churn.
        val redrawMoveThreshold = if (movingBySpeed) minOf(minMoveMeters, 4.5) else minMoveMeters
        val intervalOk = (nowMs - lastRedrawMs) >= minRedrawIntervalMs
        val shouldRedraw = intervalOk && (distFromRendered >= redrawMoveThreshold || headingDelta >= headingDeadbandDeg)

        if (shouldRedraw) {
            lastRenderedPos = pos
            lastRenderedHeading = lockedHeading
            lastRedrawMs = nowMs
        }

        return MotionState(pos, lockedHeading, isCurrentlyMoving, shouldRedraw)
    }

    fun onCompassHeading(rawHeadingDeg: Float, nowMs: Long): MotionState? {
        val pos = filteredPos ?: return null
        // While walking/driving, GPS/road bearing owns heading — ignore compass jitter completely
        if (isCurrentlyMoving) {
            pendingTurnStartMs = 0L
            return null
        }

        val norm = normalizeDeg(rawHeadingDeg)
        val deltaFromLocked = shortestAngleDelta(norm, lockedHeading)
        if (deltaFromLocked < headingDeadbandDeg) {
            // Small glance left/right — reset pending turn and keep map rock-steady
            pendingTurnStartMs = 0L
            return null
        }

        if (sustainedTurnHoldMs > 0L) {
            if (pendingTurnStartMs == 0L || shortestAngleDelta(norm, pendingTurnHeading) > 25f) {
                pendingTurnStartMs = nowMs
                pendingTurnHeading = norm
                return null
            }

            // Only rotate map if the user holds the new direction for >= sustainedTurnHoldMs
            if (nowMs - pendingTurnStartMs < sustainedTurnHoldMs) {
                return null
            }
        }
        if (nowMs - lastRedrawMs < minRedrawIntervalMs) {
            return null
        }

        lockedHeading = norm
        pendingTurnStartMs = 0L
        lastRenderedHeading = lockedHeading
        // Do NOT overwrite lastRenderedPos here so walking displacement is never lost!
        lastRedrawMs = nowMs
        return MotionState(pos, lockedHeading, isMoving = false, shouldRedraw = true)
    }

    data class RouteSnapResult(
        val point: GeoPoint,
        val distanceMeters: Double,
        val segmentBearingDeg: Float,
        val segmentIndex: Int = 0,
        val progressMeters: Double = 0.0
    )

    companion object {
        fun normalizeDeg(deg: Float): Float = ((deg % 360f) + 360f) % 360f

        fun shortestAngleDelta(a: Float, b: Float): Float {
            // The old `if (b < -100f) return 180f` sentinel was meant for "no heading", but it also
            // fired for any real heading below -100 degrees (e.g. a west-south-west bearing of
            // -120), reporting a full 180 degree turn. Callers that mean "no heading" pass NaN.
            if (a.isNaN() || b.isNaN()) return 180f
            val diff = abs(normalizeDeg(a) - normalizeDeg(b))
            return if (diff > 180f) 360f - diff else diff
        }

        fun blendAngle(from: Float, to: Float, alpha: Float): Float {
            var diff = normalizeDeg(to) - normalizeDeg(from)
            if (diff > 180f) diff -= 360f
            if (diff < -180f) diff += 360f
            return normalizeDeg(from + diff * alpha)
        }

        /**
         * Projects [pos] onto the closest segment of [routePoints] using local flat-earth meters.
         * Returns null if no route is active or [pos] is farther than [maxSnapMeters] from the road.
         */
        fun snapToRoute(
            pos: GeoPoint,
            routePoints: List<GeoPoint>,
            maxSnapMeters: Double = 18.0
        ): RouteSnapResult? {
            if (routePoints.size < 2) return null
            val cosLat = kotlin.math.cos(Math.toRadians(pos.lat)).coerceAtLeast(0.01)
            val mPerDegLat = 111_320.0
            val mPerDegLon = 111_320.0 * cosLat

            var bestDist = Double.MAX_VALUE
            var bestPt: GeoPoint? = null
            var bestBearing = 0f
            var bestSegIdx = 0
            var bestProgress = 0.0
            var cumDist = 0.0

            for (i in 0 until routePoints.size - 1) {
                val a = routePoints[i]
                val b = routePoints[i + 1]
                val ax = (a.lon - pos.lon) * mPerDegLon
                val ay = (a.lat - pos.lat) * mPerDegLat
                val bx = (b.lon - pos.lon) * mPerDegLon
                val by = (b.lat - pos.lat) * mPerDegLat
                val dx = bx - ax
                val dy = by - ay
                val lenSq = dx * dx + dy * dy
                val segLen = kotlin.math.sqrt(lenSq)
                val t = if (lenSq > 1e-6) ((-ax * dx - ay * dy) / lenSq).coerceIn(0.0, 1.0) else 0.0
                val px = ax + t * dx
                val py = ay + t * dy
                val dist = kotlin.math.hypot(px, py)
                if (dist < bestDist) {
                    bestDist = dist
                    bestPt = GeoPoint(
                        lat = a.lat + t * (b.lat - a.lat),
                        lon = a.lon + t * (b.lon - a.lon)
                    )
                    bestBearing = GeoMath.bearingDegrees(a, b)
                    bestSegIdx = i
                    bestProgress = cumDist + t * segLen
                }
                cumDist += segLen
            }

            val snapped = bestPt ?: return null
            return if (bestDist <= maxSnapMeters) {
                RouteSnapResult(snapped, bestDist, bestBearing, bestSegIdx, bestProgress)
            } else {
                null
            }
        }

        /**
         * Computes the smooth forward bearing looking [lookAheadMeters] AHEAD along [routePoints]
         * from the user's snapped position (never looks backward at already-passed route points!).
         */
        fun computeRouteForwardBearing(
            pos: GeoPoint,
            routePoints: List<GeoPoint>,
            lookAheadMeters: Double = 25.0,
            maxSnapMeters: Double = 30.0
        ): Float? {
            val snap = snapToRoute(pos, routePoints, maxSnapMeters = maxSnapMeters) ?: return null
            var remaining = lookAheadMeters
            var cur = snap.point
            for (i in (snap.segmentIndex + 1) until routePoints.size) {
                val next = routePoints[i]
                val seg = GeoMath.distanceMeters(cur, next)
                if (seg >= remaining && seg > 1e-3) {
                    val f = remaining / seg
                    val target = GeoPoint(
                        lat = cur.lat + (next.lat - cur.lat) * f,
                        lon = cur.lon + (next.lon - cur.lon) * f
                    )
                    return GeoMath.bearingDegrees(snap.point, target)
                }
                remaining -= seg
                cur = next
            }
            val end = routePoints.last()
            return if (GeoMath.distanceMeters(snap.point, end) >= 3.0) {
                GeoMath.bearingDegrees(snap.point, end)
            } else {
                snap.segmentBearingDeg
            }
        }
    }
}

/**
 * Pure off-route detector for automatic route recalculation (100% JVM unit-testable).
 *
 * Requires [confirmFixes] consecutive fixes beyond [offRouteMeters] (or a single unambiguous fix
 * beyond [immediateRerouteMeters]) and enforces [cooldownMs] between reroutes so a single GPS
 * spike never thrashes OSRM while genuinely walking the wrong direction recalculates promptly.
 */
class OffRouteDetector(
    private val offRouteMeters: Double = 30.0,
    private val immediateRerouteMeters: Double = 55.0,
    private val confirmFixes: Int = 2,
    private val cooldownMs: Long = 7_000L
) {
    private var consecutiveOffRoute: Int = 0
    private var lastRerouteMs: Long = 0L

    fun reset() {
        consecutiveOffRoute = 0
        lastRerouteMs = 0L
    }

    /** Call once a reroute request is launched so cooldown starts immediately. */
    fun markRerouteStarted(nowMs: Long) {
        consecutiveOffRoute = 0
        lastRerouteMs = nowMs
    }

    /** Returns true when [pos] is confirmed off [routePoints] and ready to recalculate. */
    fun shouldReroute(pos: GeoPoint, routePoints: List<GeoPoint>, nowMs: Long): Boolean {
        if (routePoints.size < 2) return false
        val onRoute = NavigationMotionFilter.snapToRoute(pos, routePoints, maxSnapMeters = offRouteMeters) != null
        if (onRoute) {
            consecutiveOffRoute = 0
            return false
        }
        val farOff = NavigationMotionFilter.snapToRoute(pos, routePoints, maxSnapMeters = immediateRerouteMeters) == null
        consecutiveOffRoute++
        val cooldownElapsed = lastRerouteMs == 0L || (nowMs - lastRerouteMs) >= cooldownMs
        if (!cooldownElapsed) return false
        return farOff || consecutiveOffRoute >= confirmFixes
    }
}

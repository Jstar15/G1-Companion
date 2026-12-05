package com.example.fahrplan.navigate

import kotlin.math.abs

data class MotionState(
    val position: GeoPoint,
    val headingDegrees: Float,
    val isMoving: Boolean,
    val shouldRedraw: Boolean
)

/**
 * Smooths noisy GPS + compass readings so the mini-map stays calm and rock-solid:
 * 1. Filters out low-accuracy indoor GPS bounces (> 35m accuracy or < 6m jitter).
 * 2. When moving (>= 1.3 m/s), locks heading to GPS travel bearing (ignores phone tilt/glances).
 * 3. When stationary, ignores brief glances left/right — only rotates when a >= 28 deg turn
 *    is sustained for >= 1.2 seconds.
 */
class NavigationMotionFilter(
    private val maxAccuracyMeters: Float = 35f,
    private val minMoveMeters: Double = 6.0,
    private val movingSpeedThresholdMps: Float = 2.0f,
    private val headingDeadbandDeg: Float = 12f,
    private val sustainedTurnHoldMs: Long = 0L,
    private val minRedrawIntervalMs: Long = 1_200L
) {
    private var filteredPos: GeoPoint? = null
    private var lastRenderedPos: GeoPoint? = null
    private var lockedHeading: Float = 0f
    private var lastRenderedHeading: Float = -999f
    private var lastRedrawMs: Long = 0L

    private var isCurrentlyMoving: Boolean = false
    private var lastMovingMs: Long = 0L

    // Tracks whether a stationary heading turn has been sustained long enough to be intentional
    private var pendingTurnStartMs: Long = 0L
    private var pendingTurnHeading: Float = 0f

    fun onGpsFix(
        rawPos: GeoPoint,
        accuracyMeters: Float,
        speedMps: Float,
        bearingDegrees: Float?,
        nowMs: Long
    ): MotionState? {
        val current = filteredPos
        if (current == null) {
            // Accept first fix even if coarse so initial map renders immediately
            filteredPos = rawPos
            lastRenderedPos = rawPos
            if (bearingDegrees != null && speedMps >= movingSpeedThresholdMps) {
                lockedHeading = normalizeDeg(bearingDegrees)
            }
            isCurrentlyMoving = speedMps >= movingSpeedThresholdMps
            if (isCurrentlyMoving) lastMovingMs = nowMs
            lastRenderedHeading = lockedHeading
            lastRedrawMs = nowMs
            return MotionState(rawPos, lockedHeading, isCurrentlyMoving, shouldRedraw = true)
        }

        // Ignore poor-accuracy indoor GPS jumps
        if (accuracyMeters > maxAccuracyMeters) {
            return null
        }

        val moved = GeoMath.distanceMeters(current, rawPos)
        val jitterFloor = maxOf(minMoveMeters, accuracyMeters * 0.45)

        val movingNow = speedMps >= movingSpeedThresholdMps
        if (movingNow) {
            isCurrentlyMoving = true
            lastMovingMs = nowMs
        } else if (nowMs - lastMovingMs > 4_000L) {
            isCurrentlyMoving = false
        }

        if (moved >= jitterFloor) {
            val alpha = if (movingNow) 0.72 else 0.35
            filteredPos = GeoPoint(
                lat = current.lat + (rawPos.lat - current.lat) * alpha,
                lon = current.lon + (rawPos.lon - current.lon) * alpha
            )
        }

        // When actually moving, trust GPS travel bearing and ignore compass/hand glances
        if (movingNow && bearingDegrees != null) {
            lockedHeading = blendAngle(lockedHeading, normalizeDeg(bearingDegrees), 0.45f)
            pendingTurnStartMs = 0L
        }

        val pos = filteredPos!!
        val distFromRendered = lastRenderedPos?.let { GeoMath.distanceMeters(it, pos) } ?: Double.MAX_VALUE
        val headingDelta = shortestAngleDelta(lockedHeading, lastRenderedHeading)
        val intervalOk = (nowMs - lastRedrawMs) >= minRedrawIntervalMs
        val shouldRedraw = intervalOk && (distFromRendered >= minMoveMeters || headingDelta >= headingDeadbandDeg)

        if (shouldRedraw) {
            lastRenderedPos = pos
            lastRenderedHeading = lockedHeading
            lastRedrawMs = nowMs
        }

        return MotionState(pos, lockedHeading, isCurrentlyMoving, shouldRedraw)
    }

    fun onCompassHeading(rawHeadingDeg: Float, nowMs: Long): MotionState? {
        val pos = filteredPos ?: return null
        // While walking/driving, GPS travel bearing owns heading — ignore compass jitter completely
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
        lastRenderedPos = pos
        lastRedrawMs = nowMs
        return MotionState(pos, lockedHeading, isMoving = false, shouldRedraw = true)
    }

    companion object {
        fun normalizeDeg(deg: Float): Float = ((deg % 360f) + 360f) % 360f

        fun shortestAngleDelta(a: Float, b: Float): Float {
            if (b < -100f) return 180f
            val diff = abs(normalizeDeg(a) - normalizeDeg(b))
            return if (diff > 180f) 360f - diff else diff
        }

        fun blendAngle(from: Float, to: Float, alpha: Float): Float {
            var diff = normalizeDeg(to) - normalizeDeg(from)
            if (diff > 180f) diff -= 360f
            if (diff < -180f) diff += 360f
            return normalizeDeg(from + diff * alpha)
        }
    }
}

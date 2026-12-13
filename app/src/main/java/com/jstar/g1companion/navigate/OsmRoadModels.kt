package com.jstar.g1companion.navigate

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class GeoPoint(
    val lat: Double,
    val lon: Double
)

enum class RoadClass {
    MAJOR,
    SECONDARY,
    RESIDENTIAL,
    FOOTWAY
}

data class RoadSegment(
    val name: String?,
    val roadClass: RoadClass,
    val points: List<GeoPoint>
)

data class LocalRoadSnapshot(
    val center: GeoPoint,
    val radiusMeters: Double,
    val roads: List<RoadSegment>,
    val fetchedAtMs: Long
)

object GeoMath {
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val sinDLat = sin(dLat / 2.0)
        val sinDLon = sin(dLon / 2.0)
        val h = sinDLat * sinDLat + cos(lat1) * cos(lat2) * sinDLon * sinDLon
        return 2.0 * EARTH_RADIUS_M * atan2(sqrt(h), sqrt((1.0 - h).coerceAtLeast(0.0)))
    }

    /** Initial compass bearing in degrees [0..360) from [from] to [to] (0=N, 90=E, 180=S, 270=W). */
    fun bearingDegrees(from: GeoPoint, to: GeoPoint): Float {
        val lat1 = Math.toRadians(from.lat)
        val lat2 = Math.toRadians(to.lat)
        val dLon = Math.toRadians(to.lon - from.lon)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        val deg = Math.toDegrees(atan2(y, x))
        return (((deg % 360.0) + 360.0) % 360.0).toFloat()
    }

    /** Projects [point] [meters] along [bearingDeg] on the sphere (great-circle destination). */
    fun offset(point: GeoPoint, bearingDeg: Float, meters: Double): GeoPoint {
        val angular = meters / EARTH_RADIUS_M
        val bearing = Math.toRadians(bearingDeg.toDouble())
        val lat1 = Math.toRadians(point.lat)
        val lon1 = Math.toRadians(point.lon)
        // asin() is only defined on [-1, 1]; accumulated float error made it NaN, which then
        // propagated into the tile coordinates and the minimap.
        val sinLat2 = (sin(lat1) * cos(angular) + cos(lat1) * sin(angular) * cos(bearing))
            .coerceIn(-1.0, 1.0)
        val lat2 = asin(sinLat2)
        val lon2 = lon1 + atan2(
            sin(bearing) * sin(angular) * cos(lat1),
            cos(angular) - sin(lat1) * sin(lat2)
        )
        return GeoPoint(Math.toDegrees(lat2), Math.toDegrees(lon2))
    }

    /** Signed shortest turn angle in [-180..+180]: positive = turn right, negative = turn left. */
    fun signedAngleDelta(fromDeg: Float, toDeg: Float): Float {
        var diff = (((toDeg - fromDeg) % 360f) + 360f) % 360f
        if (diff > 180f) diff -= 360f
        return diff
    }

    /** Extracts a cardinal bearing from Google Maps instructions like "Head northeast on..." */
    fun parseCardinalBearing(instruction: String): Float? {
        val lower = instruction.lowercase()
        val pairs = listOf(
            "northeast" to 45f, "north-east" to 45f,
            "northwest" to 315f, "north-west" to 315f,
            "southeast" to 135f, "south-east" to 135f,
            "southwest" to 225f, "south-west" to 225f,
            "north" to 0f, "east" to 90f, "south" to 180f, "west" to 270f
        )
        for ((word, deg) in pairs) {
            if (Regex("\\b$word\\b").containsMatchIn(lower)) return deg
        }
        return null
    }
}

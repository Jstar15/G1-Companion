package com.example.fahrplan.navigate

import android.util.Log
import com.example.fahrplan.utils.SafeProxySelector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

data class DestinationInfo(
    val name: String,
    val point: GeoPoint
)

data class OverviewViewport(
    val zoom: Int,
    val centerTileX: Double,
    val centerTileY: Double,
    val minTileX: Int,
    val maxTileX: Int,
    val minTileY: Int,
    val maxTileY: Int
)

/**
 * Pure bounding-box & auto-zoom math for fitting Current Location + Destination + Route
 * inside the 488x272 G1 Head-Up Overview Map — 100% JVM unit-testable.
 */
object OverviewBoundsMath {
    const val OVERVIEW_WIDTH = 488
    const val OVERVIEW_HEIGHT = 136

    /**
     * Picks the highest zoom level between [minZoom] and [maxZoom] where all [points] fit comfortably
     * inside [width]x[height] with [paddingRatio] margin on each side.
     */
    fun fitPoints(
        points: List<GeoPoint>,
        width: Int = OVERVIEW_WIDTH,
        height: Int = OVERVIEW_HEIGHT,
        paddingRatio: Double = 0.22,
        minZoom: Int = 4,
        maxZoom: Int = 16
    ): OverviewViewport {
        require(points.isNotEmpty()) { "points must not be empty" }
        val usableW = width * (1.0 - 2.0 * paddingRatio)
        val usableH = height * (1.0 - 2.0 * paddingRatio)

        var chosenZoom = minZoom
        for (z in maxZoom downTo minZoom) {
            var minX = Double.POSITIVE_INFINITY
            var maxX = Double.NEGATIVE_INFINITY
            var minY = Double.POSITIVE_INFINITY
            var maxY = Double.NEGATIVE_INFINITY
            for (pt in points) {
                val t = SlippyTileMath.latLonToTile(pt.lat, pt.lon, z)
                minX = min(minX, t.tileX)
                maxX = max(maxX, t.tileX)
                minY = min(minY, t.tileY)
                maxY = max(maxY, t.tileY)
            }
            val spanPxX = (maxX - minX) * SlippyTileMath.TILE_SIZE
            val spanPxY = (maxY - minY) * SlippyTileMath.TILE_SIZE
            if (spanPxX <= usableW && spanPxY <= usableH) {
                chosenZoom = z
                break
            }
        }

        var minX = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        for (pt in points) {
            val t = SlippyTileMath.latLonToTile(pt.lat, pt.lon, chosenZoom)
            minX = min(minX, t.tileX)
            maxX = max(maxX, t.tileX)
            minY = min(minY, t.tileY)
            maxY = max(maxY, t.tileY)
        }

        val centerTileX = (minX + maxX) / 2.0
        val centerTileY = (minY + maxY) / 2.0
        val halfTilesW = (width / 2.0) / SlippyTileMath.TILE_SIZE
        val halfTilesH = (height / 2.0) / SlippyTileMath.TILE_SIZE
        val maxIdx = (1 shl chosenZoom) - 1

        return OverviewViewport(
            zoom = chosenZoom,
            centerTileX = centerTileX,
            centerTileY = centerTileY,
            minTileX = floor(centerTileX - halfTilesW).toInt().coerceIn(0, maxIdx),
            maxTileX = floor(centerTileX + halfTilesW).toInt().coerceIn(0, maxIdx),
            minTileY = floor(centerTileY - halfTilesH).toInt().coerceIn(0, maxIdx),
            maxTileY = floor(centerTileY + halfTilesH).toInt().coerceIn(0, maxIdx)
        )
    }

    /**
     * Converts a geographic coordinate to exact pixel (x, y) inside the 488x272 overview frame.
     */
    fun geoToOverviewPixel(
        point: GeoPoint,
        viewport: OverviewViewport,
        width: Int = OVERVIEW_WIDTH,
        height: Int = OVERVIEW_HEIGHT
    ): Pair<Float, Float> {
        val t = SlippyTileMath.latLonToTile(point.lat, point.lon, viewport.zoom)
        val px = (width / 2.0 + (t.tileX - viewport.centerTileX) * SlippyTileMath.TILE_SIZE).toFloat()
        val py = (height / 2.0 + (t.tileY - viewport.centerTileY) * SlippyTileMath.TILE_SIZE).toFloat()
        return px to py
    }

    /**
     * Returns true if [point] lies comfortably inside the given [viewport] with at least [marginPx]
     * clearance from all edges.
     */
    fun isInsideViewport(
        point: GeoPoint,
        viewport: OverviewViewport,
        marginPx: Float = 16f,
        width: Int = OVERVIEW_WIDTH,
        height: Int = OVERVIEW_HEIGHT
    ): Boolean {
        val (px, py) = geoToOverviewPixel(point, viewport, width, height)
        return px in marginPx..(width - marginPx) && py in marginPx..(height - marginPx)
    }
}

/** One live GPS sample fed to OSRM's map-matching service. */
data class TracePoint(
    val point: GeoPoint,
    val timestampSec: Long,
    val accuracyMeters: Float
)

/**
 * Pure JSON parsers for Nominatim geocoding & OSRM route geometry — 100% JVM unit-testable.
 */
object DestinationJsonParser {    fun parseNominatimFirst(json: String): DestinationInfo? =
        parseNominatimBest(json, near = null, preferredBearingDeg = null)

    /**
     * Parses all Nominatim candidates and selects the closest road/place to [near].
     * When [preferredBearingDeg] is known (e.g. "Head north on ..."), prefers candidates
     * aligned with that heading over a duplicate street name in the opposite direction.
     */
    fun parseNominatimBest(
        json: String,
        near: GeoPoint?,
        preferredBearingDeg: Float? = null
    ): DestinationInfo? {
        val arr = JSONArray(json)
        if (arr.length() == 0) return null
        val candidates = ArrayList<DestinationInfo>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val lat = obj.optString("lat").toDoubleOrNull() ?: continue
            val lon = obj.optString("lon").toDoubleOrNull() ?: continue
            val display = obj.optString("display_name", "")
            val shortName = obj.optString("name", "").ifBlank {
                display.split(",").take(2).joinToString(",").trim()
            }.ifBlank { "Destination" }
            candidates.add(DestinationInfo(shortName, GeoPoint(lat, lon)))
        }
        if (candidates.isEmpty()) return null
        if (near == null) return candidates.first()

        return candidates.minByOrNull { cand ->
            val dist = GeoMath.distanceMeters(near, cand.point)
            val bearingPenalty = if (preferredBearingDeg != null && dist > 15.0) {
                val bearing = GeoMath.bearingDegrees(near, cand.point)
                val delta = NavigationMotionFilter.shortestAngleDelta(bearing, preferredBearingDeg)
                // Mild penalty (up to +350m equivalent) if candidate is behind the stated direction
                (delta / 180.0) * 350.0
            } else {
                0.0
            }
            dist + bearingPenalty
        }
    }

    fun parseOsrmRoute(json: String): List<GeoPoint> {
        val root = JSONObject(json)
        val routes = root.optJSONArray("routes") ?: return emptyList()
        if (routes.length() == 0) return emptyList()
        val geom = routes.getJSONObject(0).optJSONObject("geometry") ?: return emptyList()
        val coords = geom.optJSONArray("coordinates") ?: return emptyList()
        val out = ArrayList<GeoPoint>(coords.length())
        for (i in 0 until coords.length()) {
            val pair = coords.optJSONArray(i) ?: continue
            if (pair.length() < 2) continue
            val lon = pair.optDouble(0, Double.NaN)
            val lat = pair.optDouble(1, Double.NaN)
            if (!lat.isNaN() && !lon.isNaN()) {
                out.add(GeoPoint(lat, lon))
            }
        }
        return out
    }

    /** Best matching geometry from OSRM's `/match` response (first matching with >=2 points). */
    fun parseOsrmMatch(json: String): List<GeoPoint> {
        val root = JSONObject(json)
        val matchings = root.optJSONArray("matchings") ?: return emptyList()
        for (m in 0 until matchings.length()) {
            val matching = matchings.optJSONObject(m) ?: continue
            val geom = matching.optJSONObject("geometry") ?: continue
            val coords = geom.optJSONArray("coordinates") ?: continue
            val out = ArrayList<GeoPoint>(coords.length())
            for (i in 0 until coords.length()) {
                val pair = coords.optJSONArray(i) ?: continue
                if (pair.length() < 2) continue
                val lon = pair.optDouble(0, Double.NaN)
                val lat = pair.optDouble(1, Double.NaN)
                if (!lat.isNaN() && !lon.isNaN()) out.add(GeoPoint(lat, lon))
            }
            if (out.size >= 2) return out
        }
        return emptyList()
    }
}

/**
 * Zero-API-key destination search (OpenStreetMap Nominatim) + route polyline (OSRM).
 */
class DestinationRouteFetcher {
    companion object {
        private const val TAG = "DestinationRouteFetcher"
        private const val USER_AGENT = "G1Companion/1.2 (Android; Even Realities G1)"

        private val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .proxySelector(SafeProxySelector())
                .connectTimeout(7, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
        }
    }

    suspend fun searchDestination(
        query: String,
        biasNear: GeoPoint?,
        boxHalfDeg: Double = 0.25,
        bounded: Boolean = false,
        preferredBearingDeg: Float? = null
    ): DestinationInfo? = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext null
        try {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val biasParam = if (biasNear != null) {
                val boundedParam = if (bounded) "&bounded=1" else ""
                "&viewbox=${biasNear.lon - boxHalfDeg},${biasNear.lat + boxHalfDeg},${biasNear.lon + boxHalfDeg},${biasNear.lat - boxHalfDeg}$boundedParam"
            } else {
                ""
            }
            val url = "https://nominatim.openstreetmap.org/search?q=$encoded&format=json&limit=8$biasParam"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "Nominatim HTTP ${resp.code}")
                    return@withContext null
                }
                val body = resp.body?.string() ?: return@withContext null
                DestinationJsonParser.parseNominatimBest(body, biasNear, preferredBearingDeg)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Destination search failed: ${e.message}")
            null
        }
    }

    suspend fun fetchRoutePolyline(
        origin: GeoPoint,
        destination: GeoPoint,
        driving: Boolean
    ): List<GeoPoint> = withContext(Dispatchers.IO) {
        // router.project-osrm.org only hosts car routing even on /foot/!
        // Use OSM's dedicated pedestrian OSRM server (routing.openstreetmap.de/routed-foot) for walking
        // so footpaths & two-way sidewalks match Google Maps Walking instead of car one-ways.
        val urls = if (driving) {
            listOf(
                "https://router.project-osrm.org/route/v1/driving/${origin.lon},${origin.lat};${destination.lon},${destination.lat}?overview=full&geometries=geojson"
            )
        } else {
            listOf(
                "https://routing.openstreetmap.de/routed-foot/route/v1/foot/${origin.lon},${origin.lat};${destination.lon},${destination.lat}?overview=full&geometries=geojson",
                "https://router.project-osrm.org/route/v1/driving/${origin.lon},${origin.lat};${destination.lon},${destination.lat}?overview=full&geometries=geojson"
            )
        }
        for (url in urls) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        Log.w(TAG, "OSRM HTTP ${resp.code} for $url")
                    } else {
                        val body = resp.body?.string()
                        if (body != null) {
                            val pts = DestinationJsonParser.parseOsrmRoute(body)
                            if (pts.size >= 2) return@withContext pts
                        }
                    }
                    Unit
                }
            } catch (e: Exception) {
                Log.w(TAG, "OSRM route failed: ${e.message}")
            }
        }
        emptyList()
    }

    /**
     * Online HMM map-matching of the recent GPS trace (OSRM `/match`). No API key and no map
     * download; works anywhere the public OSRM servers do. Returns the road geometry the user has
     * actually travelled, so the HUD can colour the road under them even without a destination.
     */
    suspend fun matchTrace(
        points: List<TracePoint>,
        driving: Boolean
    ): List<GeoPoint> = withContext(Dispatchers.IO) {
        if (points.size < 2) return@withContext emptyList()
        val coords = points.joinToString(";") { "${it.point.lon},${it.point.lat}" }
        val timestamps = points.joinToString(";") { it.timestampSec.toString() }
        val radiuses = points.joinToString(";") {
            it.accuracyMeters.coerceIn(5f, 50f).toInt().toString()
        }
        val bases = if (driving) {
            listOf("https://router.project-osrm.org/match/v1/driving")
        } else {
            listOf(
                "https://routing.openstreetmap.de/routed-foot/match/v1/foot",
                "https://router.project-osrm.org/match/v1/driving"
            )
        }
        for (base in bases) {
            val url = "$base/$coords?geometries=geojson&overview=full&tidy=true" +
                "&timestamps=$timestamps&radiuses=$radiuses"
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        Log.w(TAG, "OSRM match HTTP ${resp.code} for $base")
                    } else {
                        val body = resp.body?.string()
                        if (body != null) {
                            val pts = DestinationJsonParser.parseOsrmMatch(body)
                            if (pts.size >= 2) return@withContext pts
                        }
                    }
                    Unit
                }
            } catch (e: Exception) {
                Log.w(TAG, "OSRM match failed: ${e.message}")
            }
        }
        emptyList()
    }
}

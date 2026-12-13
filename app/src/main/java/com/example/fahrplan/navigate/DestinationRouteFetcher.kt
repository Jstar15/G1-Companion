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
    val point: GeoPoint,
    /** Full Nominatim display name/address, e.g. "Big Ben, Westminster, London". */
    val address: String = name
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

/** One manoeuvre in an OSRM route, with its cumulative distance from the origin. */
data class OsrmStep(
    val endDistanceMeters: Double,
    val type: String,
    val modifier: String,
    val roadName: String
)

data class OsrmRoute(
    val points: List<GeoPoint>,
    val steps: List<OsrmStep>,
    val distanceMeters: Double,
    val durationSeconds: Double
)

/**
 * Pure JSON parsers for Nominatim geocoding & OSRM route geometry — 100% JVM unit-testable.
 */
object DestinationJsonParser {
    fun parseNominatimFirst(json: String): DestinationInfo? =
        parseNominatimBest(json, near = null, preferredBearingDeg = null)

    /** Photon (komoot) suggestions: local-first autocomplete, open data, no API key. */
    fun parsePhotonSuggestions(json: String): List<DestinationInfo> {
        val root = JSONObject(json)
        val features = root.optJSONArray("features") ?: return emptyList()
        val out = ArrayList<DestinationInfo>(features.length())
        for (i in 0 until features.length()) {
            val feature = features.optJSONObject(i) ?: continue
            val props = feature.optJSONObject("properties") ?: continue
            val geom = feature.optJSONObject("geometry") ?: continue
            val coords = geom.optJSONArray("coordinates") ?: continue
            if (coords.length() < 2) continue
            val lon = coords.optDouble(0, Double.NaN)
            val lat = coords.optDouble(1, Double.NaN)
            if (lat.isNaN() || lon.isNaN()) continue
            val name = props.optString("name").ifBlank {
                props.optString("street").ifBlank { "Destination" }
            }
            val parts = ArrayList<String>(5)
            parts.add(name)
            val house = props.optString("housenumber")
            val street = props.optString("street")
            if (street.isNotBlank() && !name.contains(street, ignoreCase = true)) {
                parts.add(if (house.isNotBlank()) "$house $street" else street)
            }
            val city = props.optString("city").ifBlank { props.optString("district") }
            if (city.isNotBlank() && !name.contains(city, ignoreCase = true)) parts.add(city)
            props.optString("postcode").takeIf { it.isNotBlank() }?.let { parts.add(it) }
            props.optString("country").takeIf { it.isNotBlank() }?.let { parts.add(it) }
            out.add(DestinationInfo(name, GeoPoint(lat, lon), parts.joinToString(", ")))
        }
        return out
    }

    /** Ordered Nominatim results for the autocomplete dropdown. */
    fun parseNominatimSuggestions(json: String): List<DestinationInfo> {
        val arr = JSONArray(json)
        val out = ArrayList<DestinationInfo>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val lat = obj.optString("lat").toDoubleOrNull() ?: continue
            val lon = obj.optString("lon").toDoubleOrNull() ?: continue
            val display = obj.optString("display_name", "")
            val name = obj.optString("name", "").ifBlank {
                display.substringBefore(",").trim()
            }.ifBlank { "Destination" }
            out.add(DestinationInfo(name, GeoPoint(lat, lon), display.ifBlank { name }))
        }
        return out
    }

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
            candidates.add(DestinationInfo(shortName, GeoPoint(lat, lon), display.ifBlank { shortName }))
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

    /** Full route with OSRM manoeuvre steps (for our own turn-by-turn cues). */
    fun parseOsrmRouteWithSteps(json: String): OsrmRoute? {
        val root = JSONObject(json)
        val routes = root.optJSONArray("routes") ?: return null
        if (routes.length() == 0) return null
        val route = routes.getJSONObject(0)
        val geom = route.optJSONObject("geometry") ?: return null
        val coords = geom.optJSONArray("coordinates") ?: return null
        val points = ArrayList<GeoPoint>(coords.length())
        for (i in 0 until coords.length()) {
            val pair = coords.optJSONArray(i) ?: continue
            if (pair.length() < 2) continue
            val lon = pair.optDouble(0, Double.NaN)
            val lat = pair.optDouble(1, Double.NaN)
            if (!lat.isNaN() && !lon.isNaN()) points.add(GeoPoint(lat, lon))
        }
        if (points.size < 2) return null

        val steps = ArrayList<OsrmStep>()
        var cumulative = 0.0
        val legs = route.optJSONArray("legs")
        if (legs != null) {
            for (l in 0 until legs.length()) {
                val leg = legs.optJSONObject(l) ?: continue
                val legSteps = leg.optJSONArray("steps") ?: continue
                for (s in 0 until legSteps.length()) {
                    val step = legSteps.optJSONObject(s) ?: continue
                    val distance = step.optDouble("distance", 0.0)
                    cumulative += distance
                    val maneuver = step.optJSONObject("maneuver")
                    steps.add(
                        OsrmStep(
                            endDistanceMeters = cumulative,
                            type = maneuver?.optString("type", "") ?: "",
                            modifier = maneuver?.optString("modifier", "") ?: "",
                            roadName = step.optString("name", "").trim()
                        )
                    )
                }
            }
        }
        return OsrmRoute(
            points = points,
            steps = steps,
            distanceMeters = route.optDouble("distance", 0.0),
            durationSeconds = route.optDouble("duration", 0.0)
        )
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

    /** Photon autocomplete (local-first, no key); falls back to Nominatim if Photon is down. */
    suspend fun searchSuggestions(
        query: String,
        near: GeoPoint?,
        limit: Int = 6
    ): List<DestinationInfo> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext emptyList()
        val photon = searchPhoton(trimmed, near, limit)
        if (photon.isNotEmpty()) return@withContext photon
        try {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val biasParam = if (near != null) {
                val d = 0.5
                "&viewbox=${near.lon - d},${near.lat + d},${near.lon + d},${near.lat - d}"
            } else ""
            val url = "https://nominatim.openstreetmap.org/search?q=$encoded&format=json&limit=$limit" +
                "&addressdetails=1$biasParam"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "Nominatim suggestions HTTP ${resp.code}")
                    return@withContext emptyList()
                }
                val body = resp.body?.string() ?: return@withContext emptyList()
                DestinationJsonParser.parseNominatimSuggestions(body)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Suggestion search failed: ${e.message}")
            emptyList()
        }
    }

    suspend fun searchPhoton(
        query: String,
        near: GeoPoint?,
        limit: Int = 6
    ): List<DestinationInfo> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()
        try {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val bias = if (near != null) "&lat=${near.lat}&lon=${near.lon}" else ""
            val url = "https://photon.komoot.io/api/?q=$encoded&limit=$limit&lang=en$bias"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "Photon HTTP ${resp.code}")
                    return@withContext emptyList()
                }
                val body = resp.body?.string() ?: return@withContext emptyList()
                DestinationJsonParser.parsePhotonSuggestions(body)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Photon search failed: ${e.message}")
            emptyList()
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

    /** Like [fetchRoutePolyline], but keeps the OSRM manoeuvres so we can drive our own cues. */
    suspend fun fetchRouteWithSteps(
        origin: GeoPoint,
        destination: GeoPoint,
        driving: Boolean
    ): OsrmRoute? = withContext(Dispatchers.IO) {
        val urls = if (driving) {
            listOf(
                "https://router.project-osrm.org/route/v1/driving/${origin.lon},${origin.lat};${destination.lon},${destination.lat}?overview=full&geometries=geojson&steps=true"
            )
        } else {
            listOf(
                "https://routing.openstreetmap.de/routed-foot/route/v1/foot/${origin.lon},${origin.lat};${destination.lon},${destination.lat}?overview=full&geometries=geojson&steps=true",
                "https://router.project-osrm.org/route/v1/driving/${origin.lon},${origin.lat};${destination.lon},${destination.lat}?overview=full&geometries=geojson&steps=true"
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
                        Log.w(TAG, "OSRM steps HTTP ${resp.code}")
                    } else {
                        val body = resp.body?.string()
                        if (body != null) {
                            val parsed = DestinationJsonParser.parseOsrmRouteWithSteps(body)
                            if (parsed != null) return@withContext parsed
                        }
                    }
                    Unit
                }
            } catch (e: Exception) {
                Log.w(TAG, "OSRM steps failed: ${e.message}")
            }
        }
        null
    }
}

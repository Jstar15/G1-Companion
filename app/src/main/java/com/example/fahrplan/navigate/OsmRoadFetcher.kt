package com.example.fahrplan.navigate

import android.util.Log
import com.example.fahrplan.utils.SafeProxySelector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Fetches lightweight local street polylines around the user's GPS location
 * using the free OpenStreetMap Overpass API (no API key required).
 * Caches spatially so network fetches only happen when moving >= 180m.
 */
class OsmRoadFetcher(
    private val fetchRadiusMeters: Double = 320.0,
    private val cacheValidDistanceMeters: Double = 180.0,
    private val minCooldownMs: Long = 8_000L,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val transport: suspend (String) -> String? = { query -> defaultOverpassFetch(query) }
) {
    companion object {
        private const val TAG = "OsmRoadFetcher"
        private val OVERPASS_ENDPOINTS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter"
        )

        private val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .proxySelector(SafeProxySelector())
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .build()
        }

        private suspend fun defaultOverpassFetch(query: String): String? = withContext(Dispatchers.IO) {
            for (url in OVERPASS_ENDPOINTS) {
                try {
                    val body = FormBody.Builder().add("data", query).build()
                    val request = Request.Builder()
                        .url(url)
                        .header("User-Agent", "G1Companion/1.2 (Android)")
                        .post(body)
                        .build()
                    httpClient.newCall(request).execute().use { resp ->
                        if (resp.isSuccessful) {
                            return@withContext resp.body?.string()
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Overpass fetch failed on $url: ${e.message}")
                }
            }
            null
        }

        fun parseOverpassJson(jsonStr: String): List<RoadSegment> {
            return try {
                val root = JSONObject(jsonStr)
                val elements = root.optJSONArray("elements") ?: return emptyList()
                val result = ArrayList<RoadSegment>(elements.length())
                for (i in 0 until elements.length()) {
                    val el = elements.optJSONObject(i) ?: continue
                    if (el.optString("type") != "way") continue
                    val geom = el.optJSONArray("geometry") ?: continue
                    if (geom.length() < 2) continue

                    val tags = el.optJSONObject("tags")
                    val highway = tags?.optString("highway")?.lowercase().orEmpty()
                    val name = tags?.optString("name")?.takeIf { it.isNotBlank() }
                    val roadClass = classifyHighway(highway)

                    val pts = ArrayList<GeoPoint>(geom.length())
                    for (j in 0 until geom.length()) {
                        val node = geom.optJSONObject(j) ?: continue
                        val lat = node.optDouble("lat", Double.NaN)
                        val lon = node.optDouble("lon", Double.NaN)
                        if (!lat.isNaN() && !lon.isNaN()) {
                            pts.add(GeoPoint(lat, lon))
                        }
                    }
                    if (pts.size >= 2) {
                        result.add(RoadSegment(name = name, roadClass = roadClass, points = pts))
                    }
                }
                result
            } catch (_: Exception) {
                emptyList()
            }
        }

        private fun classifyHighway(highway: String): RoadClass = when (highway) {
            "motorway", "trunk", "primary", "motorway_link", "trunk_link", "primary_link" -> RoadClass.MAJOR
            "secondary", "tertiary", "secondary_link", "tertiary_link" -> RoadClass.SECONDARY
            "footway", "path", "pedestrian", "cycleway", "steps", "track" -> RoadClass.FOOTWAY
            else -> RoadClass.RESIDENTIAL
        }
    }

    @Volatile
    private var cached: LocalRoadSnapshot? = null

    @Volatile
    private var lastFetchAttemptMs: Long = 0L

    fun getCachedSnapshot(): LocalRoadSnapshot? = cached

    suspend fun getRoadsAround(location: GeoPoint, forceRefresh: Boolean = false): LocalRoadSnapshot? {
        val currentCache = cached
        if (!forceRefresh && currentCache != null) {
            val moved = GeoMath.distanceMeters(currentCache.center, location)
            if (moved < cacheValidDistanceMeters) {
                return currentCache
            }
        }

        val now = clock()
        if (!forceRefresh && now - lastFetchAttemptMs < minCooldownMs && currentCache != null) {
            return currentCache
        }
        lastFetchAttemptMs = now

        val radiusInt = fetchRadiusMeters.toInt()
        val query = "[out:json][timeout:8];way[\"highway\"](around:$radiusInt,${location.lat},${location.lon});out geom;"
        val raw = transport(query) ?: return currentCache
        val roads = parseOverpassJson(raw)
        if (roads.isEmpty() && currentCache != null) {
            return currentCache
        }

        val snapshot = LocalRoadSnapshot(
            center = location,
            radiusMeters = fetchRadiusMeters,
            roads = roads,
            fetchedAtMs = now
        )
        cached = snapshot
        return snapshot
    }
}

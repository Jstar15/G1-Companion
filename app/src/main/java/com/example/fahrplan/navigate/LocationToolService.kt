package com.example.fahrplan.navigate

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class NearbyPlaceResult(
    val name: String,
    val address: String,
    val point: GeoPoint,
    val distanceMeters: Double?,
    val etaMinutes: Int?,
    val travelMode: String
)

/**
 * Pure JSON formatter for returning place lookup results to the Realtime AI model.
 */
object PlaceResultFormatter {
    fun toToolOutputJson(
        query: String,
        userLocation: GeoPoint?,
        results: List<NearbyPlaceResult>,
        travelMode: String
    ): String {
        val root = JSONObject()
            .put("query", query)
            .put("mode", travelMode)
            .put("has_gps", userLocation != null)
        if (userLocation != null) {
            root.put("user_lat", round5(userLocation.lat))
            root.put("user_lon", round5(userLocation.lon))
        }
        val arr = JSONArray()
        results.forEach { place ->
            val obj = JSONObject()
                .put("name", place.name)
                .put("address", place.address)
                .put("lat", round5(place.point.lat))
                .put("lon", round5(place.point.lon))
            place.distanceMeters?.let { dist ->
                obj.put("distance_m", dist.roundToInt())
                obj.put("distance_text", formatDistance(dist))
            }
            place.etaMinutes?.let { obj.put("eta_min", it) }
            arr.put(obj)
        }
        root.put("places", arr)
        if (results.isEmpty()) {
            root.put("note", "No matching place found near the user.")
        }
        return root.toString()
    }

    fun formatDistance(meters: Double): String = when {
        meters < 1000.0 -> "${meters.roundToInt()} m"
        else -> String.format(Locale.US, "%.1f km", meters / 1000.0)
    }

    fun estimateEtaMinutes(distanceMeters: Double, travelMode: String): Int {
        val speedMps = when (travelMode.lowercase()) {
            "driving", "drive", "car" -> 11.1 // ~40 km/h urban average
            "bicycling", "bike", "cycling" -> 4.2 // ~15 km/h
            else -> 1.35 // ~4.9 km/h walking
        }
        return (distanceMeters / speedMps / 60.0).roundToInt().coerceAtLeast(1)
    }

    private fun round5(v: Double): Double = (v * 100_000.0).roundToInt() / 100_000.0
}

data class UserLocationDetails(
    val point: GeoPoint,
    val fullAddress: String?,
    val city: String?,
    val countryCode: String?
)

/**
 * Pure, JVM unit-testable builder/parser for OpenAI Responses API web_search_preview place lookups.
 */
object WebPlaceSearchProtocol {
    fun buildResponsesRequestJson(
        query: String,
        travelMode: String,
        location: UserLocationDetails?
    ): JSONObject {
        val tool = JSONObject().put("type", "web_search_preview")
        if (location != null && (!location.countryCode.isNullOrBlank() || !location.city.isNullOrBlank())) {
            val userLoc = JSONObject().put("type", "approximate")
            location.countryCode?.takeIf { it.length == 2 }?.let { userLoc.put("country", it.uppercase(Locale.US)) }
            location.city?.takeIf { it.isNotBlank() }?.let { userLoc.put("city", it) }
            tool.put("user_location", userLoc)
        }

        val whereStr = when {
            location?.fullAddress != null -> "${location.fullAddress} (GPS ${String.format(Locale.US, "%.5f", location.point.lat)}, ${String.format(Locale.US, "%.5f", location.point.lon)})"
            location != null -> "GPS ${String.format(Locale.US, "%.5f", location.point.lat)}, ${String.format(Locale.US, "%.5f", location.point.lon)}"
            else -> "unknown location"
        }

        val prompt = """
            Find the nearest matching places/businesses for "$query" near: $whereStr.
            Travel mode: $travelMode.
            List the top 1-3 closest real matches with:
            - Exact business/place name
            - Full street address and postcode (so Google Maps can navigate to the exact branch)
            - Approximate distance and $travelMode time
            - Open/closed status or hours if available
            Keep it concise plain text (no markdown links).
        """.trimIndent()

        return JSONObject()
            .put("model", "gpt-4o-mini")
            .put("tools", JSONArray().put(tool))
            .put("input", prompt)
    }

    fun extractOutputText(responseBody: String): String? {
        val root = runCatching { JSONObject(responseBody) }.getOrNull() ?: return null
        val direct = root.optString("output_text", "").trim()
        if (direct.isNotEmpty()) return direct

        val output = root.optJSONArray("output") ?: return null
        val sb = StringBuilder()
        for (i in 0 until output.length()) {
            val item = output.optJSONObject(i) ?: continue
            if (item.optString("type") != "message") continue
            val content = item.optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                val part = content.optJSONObject(j) ?: continue
                if (part.optString("type") == "output_text") {
                    val t = part.optString("text", "").trim()
                    if (t.isNotEmpty()) {
                        if (sb.isNotEmpty()) sb.append("\n")
                        sb.append(t)
                    }
                }
            }
        }
        return sb.toString().trim().takeIf { it.isNotEmpty() }
    }
}

/**
 * Modular location & nearby business/place lookup service (Android GPS + OpenAI Live Web Search + OSM fallback).
 */
class LocationToolService(private val context: Context) {

    companion object {
        private const val TAG = "LocationToolService"
        private const val USER_AGENT = "G1Companion/1.3 (Android; Even Realities G1)"
        private const val OPENAI_RESPONSES_URL = "https://api.openai.com/v1/responses"

        private val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .proxySelector(com.example.fahrplan.utils.SafeProxySelector())
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build()
        }
    }

    @SuppressLint("MissingPermission")
    fun getBestLastKnownLocation(): GeoPoint? {
        val hasFine = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOfNotNull(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        var best: Location? = null
        for (provider in providers) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (best == null || loc.time > best.time) {
                best = loc
            }
        }
        return best?.let { GeoPoint(it.latitude, it.longitude) }
    }

    /**
     * Builds a concise 1-line location context string (full street address + GPS coords)
     * to inject into the Realtime AI session instructions.
     */
    suspend fun getCurrentLocationContext(): String? = withContext(Dispatchers.IO) {
        val details = getCurrentLocationDetails() ?: return@withContext null
        val latStr = String.format(Locale.US, "%.5f", details.point.lat)
        val lonStr = String.format(Locale.US, "%.5f", details.point.lon)
        val contextLine = if (!details.fullAddress.isNullOrBlank()) {
            "User's exact current location: ${details.fullAddress} (GPS $latStr, $lonStr)."
        } else {
            "User's current GPS coordinates: $latStr, $lonStr."
        }
        Log.i(TAG, "AI location context: $contextLine")
        contextLine
    }

    suspend fun getCurrentLocationDetails(): UserLocationDetails? = withContext(Dispatchers.IO) {
        val loc = getBestLastKnownLocation() ?: return@withContext null
        val addr = reverseGeocodeRaw(loc.lat, loc.lon)
        val fullAddress = addr?.let { formatFullAddress(it) }
        val city = addr?.locality?.takeIf { it.isNotBlank() }
            ?: addr?.subAdminArea?.takeIf { it.isNotBlank() }
            ?: addr?.adminArea?.takeIf { it.isNotBlank() }
        val countryCode = addr?.countryCode?.takeIf { it.length == 2 }
        UserLocationDetails(
            point = loc,
            fullAddress = fullAddress,
            city = city,
            countryCode = countryCode
        )
    }

    /**
     * Searches real local businesses & places using OpenAI Live Web Search (web_search_preview)
     * anchored to the user's exact street address & city. Falls back to OSM Nominatim if unavailable.
     */
    suspend fun searchPlacesWithWeb(
        query: String,
        travelMode: String = "walking",
        apiKey: String
    ): String = withContext(Dispatchers.IO) {
        val details = getCurrentLocationDetails()
        val key = apiKey.trim()
        if (key.isNotEmpty() && key != "KEY_NOT_FOUND") {
            try {
                val payload = WebPlaceSearchProtocol.buildResponsesRequestJson(query, travelMode, details)
                val req = Request.Builder()
                    .url(OPENAI_RESPONSES_URL)
                    .addHeader("Authorization", "Bearer $key")
                    .post(payload.toString().toRequestBody("application/json".toMediaType()))
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        val text = WebPlaceSearchProtocol.extractOutputText(body)
                        if (!text.isNullOrBlank()) {
                            Log.i(TAG, "Web place search OK for '$query': ${text.take(180)}")
                            return@withContext JSONObject()
                                .put("query", query)
                                .put("mode", travelMode)
                                .put("user_address", details?.fullAddress ?: "")
                                .put("source", "web_search")
                                .put("results", text)
                                .toString()
                        }
                    } else {
                        Log.w(TAG, "OpenAI web_search HTTP ${resp.code}: ${body.take(240)}")
                    }
                    Unit
                }
            } catch (e: Exception) {
                Log.w(TAG, "OpenAI web_search failed, falling back to OSM: ${e.message}")
            }
        }

        // Fallback to OSM Nominatim
        val (userLoc, places) = findNearbyPlaces(query, travelMode, biasPoint = details?.point)
        PlaceResultFormatter.toToolOutputJson(query, userLoc, places, travelMode)
    }

    @Suppress("DEPRECATION")
    private fun reverseGeocodeRaw(lat: Double, lon: Double): android.location.Address? {
        return try {
            if (!Geocoder.isPresent()) return null
            val geocoder = Geocoder(context, Locale.US)
            geocoder.getFromLocation(lat, lon, 1)?.firstOrNull()
        } catch (e: Exception) {
            Log.d(TAG, "Reverse geocode skipped: ${e.message}")
            null
        }
    }

    private fun formatFullAddress(addr: android.location.Address): String? {
        val fullLine = addr.getAddressLine(0)?.trim()
        if (!fullLine.isNullOrBlank()) return fullLine

        val street = listOfNotNull(
            addr.subThoroughfare?.takeIf { it.isNotBlank() },
            addr.thoroughfare?.takeIf { it.isNotBlank() }
        ).joinToString(" ").takeIf { it.isNotBlank() }

        return listOfNotNull(
            addr.featureName?.takeIf { it.isNotBlank() && it != addr.subThoroughfare && it != addr.thoroughfare },
            street,
            addr.subLocality?.takeIf { it.isNotBlank() },
            addr.locality?.takeIf { it.isNotBlank() },
            addr.adminArea?.takeIf { it.isNotBlank() && it != addr.locality },
            addr.postalCode?.takeIf { it.isNotBlank() },
            addr.countryName?.takeIf { it.isNotBlank() }
        ).distinct().joinToString(", ").takeIf { it.isNotBlank() }
    }

    /**
     * Searches for the nearest matching places via OSM Nominatim, biased around the user's GPS,
     * and computes distance + ETA for the requested travel mode.
     */
    suspend fun findNearbyPlaces(
        query: String,
        travelMode: String = "walking",
        biasPoint: GeoPoint? = null,
        limit: Int = 3
    ): Pair<GeoPoint?, List<NearbyPlaceResult>> = withContext(Dispatchers.IO) {
        val userLoc = biasPoint ?: getBestLastKnownLocation()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext userLoc to emptyList()

        try {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val biasParam = if (userLoc != null) {
                val d = 0.18 // ~20km local search box
                "&viewbox=${userLoc.lon - d},${userLoc.lat + d},${userLoc.lon + d},${userLoc.lat - d}"
            } else ""

            val url = "https://nominatim.openstreetmap.org/search?q=$encoded&format=json&limit=${limit.coerceIn(1, 5)}$biasParam"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "Nominatim HTTP ${resp.code}")
                    return@withContext userLoc to emptyList()
                }
                val body = resp.body?.string() ?: return@withContext userLoc to emptyList()
                val arr = JSONArray(body)
                val parsed = ArrayList<NearbyPlaceResult>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val lat = obj.optString("lat").toDoubleOrNull() ?: continue
                    val lon = obj.optString("lon").toDoubleOrNull() ?: continue
                    val pt = GeoPoint(lat, lon)
                    val display = obj.optString("display_name", "")
                    val name = obj.optString("name", "").ifBlank {
                        display.split(",").firstOrNull()?.trim().orEmpty()
                    }.ifBlank { trimmed }
                    val shortAddr = display.split(",").take(5).joinToString(",").trim()
                    val distM = userLoc?.let { GeoMath.distanceMeters(it, pt) }
                    val eta = distM?.let { PlaceResultFormatter.estimateEtaMinutes(it, travelMode) }
                    parsed.add(
                        NearbyPlaceResult(
                            name = name,
                            address = shortAddr,
                            point = pt,
                            distanceMeters = distM,
                            etaMinutes = eta,
                            travelMode = travelMode
                        )
                    )
                }
                // Sort closest-first when GPS is available
                val sorted = if (userLoc != null) {
                    parsed.sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
                } else parsed
                userLoc to sorted
            }
        } catch (e: Exception) {
            Log.w(TAG, "Place search failed: ${e.message}")
            userLoc to emptyList()
        }
    }
}

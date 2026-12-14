package com.jstar.g1companion.dashboard

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.jstar.g1companion.utils.G1HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import kotlin.math.roundToInt

data class WeatherSnapshot(
    val tempC: Int,
    val feelsLikeC: Int,
    val highC: Int?,
    val lowC: Int?,
    val humidityPct: Int,
    val windKmh: Int,
    val condition: String,
    val locationName: String = ""
) {
    fun quickNoteTitle(): String = buildString {
        append("WEATHER · ")
        append(tempC)
        append("°C")
        if (locationName.isNotBlank()) {
            append(" · ")
            append(locationName.take(10))
        }
    }

    fun quickNoteBody(): String = buildString {
        append(condition)
        append(" · Feels ")
        append(feelsLikeC)
        append("°")
        if (highC != null && lowC != null) {
            append(" · H:")
            append(highC)
            append("° L:")
            append(lowC)
            append("°")
        }
        if (windKmh > 0) {
            append(" · Wind ")
            append(windKmh)
            append("km/h")
        }
    }
}

/**
 * Fetches live local weather from Open-Meteo (free, zero API key) using the phone's GPS location
 * with an automatic IP-geolocation fallback when GPS hasn't locked yet.
 */
class DashboardWeatherService(private val appContext: Context) {
    companion object {
        private const val TAG = "DashboardWeather"
        private const val CACHE_TTL_MS = 15 * 60 * 1000L

        internal fun parseOpenMeteo(json: String, locationName: String = ""): WeatherSnapshot? {
            return try {
                val root = JSONObject(json)
                val current = root.getJSONObject("current")
                val temp = current.getDouble("temperature_2m").roundToInt()
                val feels = current.optDouble("apparent_temperature", temp.toDouble()).roundToInt()
                val humidity = current.optInt("relative_humidity_2m", 0)
                val wind = current.optDouble("wind_speed_10m", 0.0).roundToInt()
                val code = current.optInt("weather_code", 0)

                val daily = root.optJSONObject("daily")
                val highs = daily?.optJSONArray("temperature_2m_max")
                val lows = daily?.optJSONArray("temperature_2m_min")
                val highC = if (highs != null && highs.length() > 0) highs.getDouble(0).roundToInt() else null
                val lowC = if (lows != null && lows.length() > 0) lows.getDouble(0).roundToInt() else null

                WeatherSnapshot(
                    tempC = temp,
                    feelsLikeC = feels,
                    highC = highC,
                    lowC = lowC,
                    humidityPct = humidity,
                    windKmh = wind,
                    condition = wmoCodeLabel(code),
                    locationName = locationName
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed to parse Open-Meteo response: ${e.message}")
                null
            }
        }

        internal fun wmoCodeLabel(code: Int): String = when (code) {
            0 -> "Clear sky"
            1 -> "Mainly clear"
            2 -> "Partly cloudy"
            3 -> "Overcast"
            45, 48 -> "Foggy"
            51, 53, 55 -> "Drizzle"
            56, 57 -> "Freezing drizzle"
            61 -> "Light rain"
            63 -> "Rain"
            65 -> "Heavy rain"
            66, 67 -> "Freezing rain"
            71, 73, 75, 77 -> "Snow"
            80, 81, 82 -> "Rain showers"
            85, 86 -> "Snow showers"
            95 -> "Thunderstorm"
            96, 99 -> "Thunderstorm & hail"
            else -> "Clear"
        }
    }

    private val client by lazy { G1HttpClient.client(connectSec = 6, readSec = 10) }
    private val cacheLock = Any()
    private var cached: WeatherSnapshot? = null
    private var cachedAtMs: Long = 0L

    fun peekCached(): WeatherSnapshot? = synchronized(cacheLock) { cached }

    fun isStale(): Boolean = synchronized(cacheLock) {
        cached == null || (System.currentTimeMillis() - cachedAtMs) > CACHE_TTL_MS
    }

    suspend fun fetchWeather(force: Boolean = false): WeatherSnapshot? {
        if (!force && !isStale()) return peekCached()
        val fresh = withContext(Dispatchers.IO) {
            val loc = resolveCoordinates() ?: return@withContext null
            val url = "https://api.open-meteo.com/v1/forecast" +
                "?latitude=${loc.first}&longitude=${loc.second}" +
                "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m" +
                "&daily=temperature_2m_max,temperature_2m_min&forecast_days=1&timezone=auto"
            try {
                val req = Request.Builder().url(url).header("User-Agent", "G1-Companion/2.0").build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        Log.w(TAG, "Open-Meteo HTTP ${resp.code}")
                        return@withContext null
                    }
                    parseOpenMeteo(resp.body?.string().orEmpty(), loc.third)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Open-Meteo fetch failed: ${e.message}")
                null
            }
        }
        if (fresh != null) {
            synchronized(cacheLock) {
                cached = fresh
                cachedAtMs = System.currentTimeMillis()
            }
            Log.i(TAG, "Cached weather: ${fresh.quickNoteTitle()} — ${fresh.quickNoteBody()}")
        }
        return fresh ?: peekCached()
    }

    /** Returns (lat, lon, optionalCityName) from GPS or IP fallback. */
    @Suppress("MissingPermission")
    private fun resolveCoordinates(): Triple<Double, Double, String>? {
        val hasFine = ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (hasFine || hasCoarse) {
            val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            val best = providers.mapNotNull { p -> runCatching { lm?.getLastKnownLocation(p) }.getOrNull() }
                .maxByOrNull { it.time }
            if (best != null) {
                return Triple(best.latitude, best.longitude, "")
            }
        }
        // Indoors / no GPS fix yet: lightweight IP geolocation fallback (no key).
        return try {
            val req = Request.Builder()
                .url("https://ipapi.co/json/")
                .header("User-Agent", "G1-Companion/2.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val obj = JSONObject(resp.body?.string().orEmpty())
                val lat = obj.optDouble("latitude", Double.NaN)
                val lon = obj.optDouble("longitude", Double.NaN)
                val city = obj.optString("city", "").trim()
                if (!lat.isNaN() && !lon.isNaN()) Triple(lat, lon, city) else null
            }
        } catch (e: Exception) {
            Log.w(TAG, "IP location fallback failed: ${e.message}")
            null
        }
    }
}

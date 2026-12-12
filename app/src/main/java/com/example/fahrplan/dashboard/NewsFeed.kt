package com.example.fahrplan.dashboard

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Minimal news source with no API key: Hacker News' public Firebase API. Used by the lens dashboard
 * News widget so looking up shows a real headline instead of "No data selected".
 */
object NewsFeed {
    private const val TOP = "https://hacker-news.firebaseio.com/v0/topstories.json"
    private const val ITEM = "https://hacker-news.firebaseio.com/v0/item/%d.json"

    suspend fun topHeadline(): String? = withContext(Dispatchers.IO) {
        runCatching {
            val topJson = fetch(TOP) ?: return@runCatching null
            val ids = JSONArray(topJson)
            val candidates = (0 until minOf(5, ids.length())).mapNotNull { index ->
                (ids.opt(index) as? Number)?.toLong()
            }
            candidates.firstNotNullOfOrNull { id ->
                val itemJson = fetch(ITEM.format(id)) ?: return@firstNotNullOfOrNull null
                JSONObject(itemJson).optString("title").takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    private fun fetch(url: String): String? {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 4_000
            readTimeout = 4_000
            requestMethod = "GET"
        }
        return try {
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.bufferedReader().use { it.readText() }
        } catch (t: Throwable) {
            null
        } finally {
            runCatching { connection.disconnect() }
        }
    }
}

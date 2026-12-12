package com.example.fahrplan.dashboard

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Free, keyless news sources for the lens dashboard News widget. BBC's public RSS feed is the
 * primary (world news, stable and widely used); Hacker News' Firebase API is the fallback.
 */
object NewsFeed {
    private const val BBC = "https://feeds.bbci.co.uk/news/world/rss.xml"
    private const val HN_TOP = "https://hacker-news.firebaseio.com/v0/topstories.json"
    private const val HN_ITEM = "https://hacker-news.firebaseio.com/v0/item/%d.json"

    suspend fun topHeadline(): String? = withContext(Dispatchers.IO) {
        runCatching { headlinFromBbc() }.getOrNull()
            ?: runCatching { headlineFromHackerNews() }.getOrNull()
    }

    private fun headlinFromBbc(): String? {
        val xml = fetch(BBC) ?: return null
        // RSS items: <item><title><![CDATA[...]]></title> …  take the first usable title.
        val items = Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(xml)
        for (item in items) {
            val raw = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
                .find(item.groupValues[1])?.groupValues?.get(1) ?: continue
            val title = raw.replace("<![CDATA[", "").replace("]]>", "")
                .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
                .trim()
            if (title.isNotEmpty()) return title
        }
        return null
    }

    private fun headlineFromHackerNews(): String? {
        val topJson = fetch(HN_TOP) ?: return null
        val ids = JSONArray(topJson)
        val candidates = (0 until minOf(5, ids.length())).mapNotNull { index ->
            (ids.opt(index) as? Number)?.toLong()
        }
        return candidates.firstNotNullOfOrNull { id ->
            val itemJson = fetch(HN_ITEM.format(id)) ?: return@firstNotNullOfOrNull null
            JSONObject(itemJson).optString("title").takeIf { it.isNotBlank() }
        }
    }

    private fun fetch(url: String): String? {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 4_000
            readTimeout = 5_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "G1-Companion/1.0")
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

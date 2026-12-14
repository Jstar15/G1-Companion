package com.jstar.g1companion.dashboard

import android.util.Log
import com.jstar.g1companion.utils.G1HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class NewsFeedSource(val label: String, val shortLabel: String) {
    MIX("Mix (Random)", "NEWS"),
    BBC_WORLD("BBC World", "BBC WORLD"),
    BBC_TECH("BBC Tech", "BBC TECH"),
    BBC_SPORT("BBC Sport", "BBC SPORT"),
    HACKER_NEWS("Hacker News", "HACKER NEWS"),
    THAILAND("Thailand News", "BANGKOK POST")
}

data class NewsItem(
    val title: String,
    val source: String,
    val summary: String = ""
)

/**
 * Fetches, caches, shuffles, and formats short news headlines from free, no-key public feeds
 * (BBC RSS, Bangkok Post RSS, Hacker News Firebase API) for the G1 5-line Head-Up card (`0x4E`).
 */
class DashboardNewsService {
    companion object {
        private const val TAG = "DashboardNews"
        private const val CACHE_TTL_MS = 25 * 60 * 1000L
        private const val MAX_LINE_CHARS = 36

        private const val URL_BBC_WORLD = "https://feeds.bbci.co.uk/news/world/rss.xml"
        private const val URL_BBC_TECH = "https://feeds.bbci.co.uk/news/technology/rss.xml"
        private const val URL_BBC_SPORT = "https://feeds.bbci.co.uk/news/sport/rss.xml"
        private const val URL_BANGKOK_POST = "https://www.bangkokpost.com/rss/data/topstories.xml"
        private const val URL_HN_TOP = "https://hacker-news.firebaseio.com/v0/topstories.json"
        private const val URL_HN_ITEM = "https://hacker-news.firebaseio.com/v0/item/%d.json"

        private val ITEM_REGEX = Regex("<item\\b[^>]*>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val TITLE_REGEX = Regex("<title\\b[^>]*>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val DESC_REGEX = Regex("<description\\b[^>]*>(.*?)</description>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val TAG_REGEX = Regex("<[^>]+>")

        internal fun parseRss(xml: String, sourceLabel: String, limit: Int = 20): List<NewsItem> {
            val out = mutableListOf<NewsItem>()
            for (match in ITEM_REGEX.findAll(xml)) {
                if (out.size >= limit) break
                val block = match.groupValues[1]
                val rawTitle = TITLE_REGEX.find(block)?.groupValues?.get(1) ?: continue
                val title = cleanXmlText(rawTitle)
                if (title.isBlank()) continue
                val rawDesc = DESC_REGEX.find(block)?.groupValues?.get(1).orEmpty()
                val summary = cleanXmlText(rawDesc)
                out.add(NewsItem(title = title, source = sourceLabel, summary = summary))
            }
            return out
        }

        internal fun cleanXmlText(raw: String): String {
            var s = raw.trim()
            if (s.startsWith("<![CDATA[") && s.endsWith("]]>")) {
                s = s.removePrefix("<![CDATA[").removeSuffix("]]>")
            }
            s = TAG_REGEX.replace(s, " ")
            s = s.replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&#39;", "'")
                .replace("&#x27;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ")
                .replace("&#8217;", "'")
                .replace("&#8216;", "'")
                .replace("&#8220;", "\"")
                .replace("&#8221;", "\"")
                .replace("&#8211;", "-")
                .replace("&#8212;", "-")
            return s.replace(Regex("\\s+"), " ").trim()
        }

        /**
         * Formats a [NewsItem] into a crisp 5-line G1 HUD card (max ~36 chars/line).
         *
         * Line 1: `HH:mm · SOURCE [idx/total]`
         * Lines 2-4: Word-wrapped headline (up to 3 lines)
         * Line 5: Short summary snippet or subtle rotation hint
         */
        internal fun formatForGlasses(
            item: NewsItem,
            index: Int,
            total: Int,
            clockTime: String = SimpleDateFormat("HH:mm", Locale.US).format(Date())
        ): List<String> {
            val counter = "[${index + 1}/${total.coerceAtLeast(1)}]"
            val headerPrefix = "$clockTime · ${item.source.uppercase(Locale.US)}"
            val maxPrefix = (MAX_LINE_CHARS - counter.length - 1).coerceAtLeast(10)
            val header = "${headerPrefix.take(maxPrefix)} $counter"

            val titleLines = wrapText(item.title, MAX_LINE_CHARS, maxLines = 3)
            val lines = mutableListOf(header)
            lines.addAll(titleLines)

            // Fill remaining space up to line 4 with summary if available, then line 5 with hint/summary.
            val cleanSummary = item.summary
                .takeIf { it.isNotBlank() && !it.equals(item.title, ignoreCase = true) }
                .orEmpty()
            val remainingLines = 5 - lines.size
            if (remainingLines > 0) {
                if (cleanSummary.isNotEmpty() && remainingLines >= 2) {
                    val summaryLines = wrapText(cleanSummary, MAX_LINE_CHARS, maxLines = remainingLines - 1)
                    lines.addAll(summaryLines)
                }
                while (lines.size < 4) lines.add("")
                lines.add(
                    if (cleanSummary.isNotEmpty() && lines.none { it == cleanSummary.take(MAX_LINE_CHARS) } && titleLines.size == 3) {
                        truncateLine(cleanSummary, MAX_LINE_CHARS)
                    } else {
                        "Look up again for next story"
                    }
                )
            }
            return lines.take(5)
        }

        internal fun wrapText(text: String, maxChars: Int, maxLines: Int): List<String> {
            val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) return listOf("")
            val lines = mutableListOf<String>()
            val current = StringBuilder()
            for (word in words) {
                if (current.isEmpty()) {
                    if (word.length <= maxChars) {
                        current.append(word)
                    } else {
                        current.append(word.take(maxChars - 1)).append('…')
                    }
                } else if (current.length + 1 + word.length <= maxChars) {
                    current.append(' ').append(word)
                } else {
                    lines.add(current.toString())
                    current.clear()
                    if (lines.size >= maxLines) {
                        val last = lines.removeAt(lines.lastIndex)
                        lines.add(truncateLine(last, maxChars, forceEllipsis = true))
                        return lines
                    }
                    if (word.length <= maxChars) {
                        current.append(word)
                    } else {
                        current.append(word.take(maxChars - 1)).append('…')
                    }
                }
            }
            if (current.isNotEmpty() && lines.size < maxLines) {
                lines.add(current.toString())
            }
            return lines
        }

        private fun truncateLine(text: String, maxChars: Int, forceEllipsis: Boolean = false): String {
            val trimmed = text.trim()
            if (!forceEllipsis && trimmed.length <= maxChars) return trimmed
            val cut = trimmed.take((maxChars - 1).coerceAtLeast(1)).trimEnd()
            return if (cut.endsWith('…')) cut else "$cut…"
        }
    }

    private val client by lazy { G1HttpClient.client(connectSec = 6, readSec = 10) }
    private val cacheLock = Any()
    private var cachedSource: NewsFeedSource? = null
    private var cachedItems: List<NewsItem> = emptyList()
    private var cachedAtMs: Long = 0L
    private var nextIndex: Int = 0

    data class RotatedHeadline(
        val item: NewsItem,
        val index: Int,
        val total: Int
    )

    fun peekCurrent(): RotatedHeadline? = synchronized(cacheLock) {
        if (cachedItems.isEmpty()) return null
        val idx = ((nextIndex - 1).coerceAtLeast(0)) % cachedItems.size
        RotatedHeadline(cachedItems[idx], idx, cachedItems.size)
    }

    fun isCacheStale(source: NewsFeedSource): Boolean = synchronized(cacheLock) {
        cachedSource != source || cachedItems.isEmpty() || (System.currentTimeMillis() - cachedAtMs) > CACHE_TTL_MS
    }

    /** Returns the next cached headline immediately (zero network latency), or null if cache is empty. */
    fun nextCached(source: NewsFeedSource): RotatedHeadline? = synchronized(cacheLock) {
        if (cachedSource != source || cachedItems.isEmpty()) return null
        val idx = nextIndex % cachedItems.size
        nextIndex = (idx + 1) % cachedItems.size
        RotatedHeadline(cachedItems[idx], idx, cachedItems.size)
    }

    suspend fun refresh(source: NewsFeedSource, force: Boolean = false): List<NewsItem> {
        if (!force && !isCacheStale(source)) {
            return synchronized(cacheLock) { cachedItems }
        }
        val fresh = withContext(Dispatchers.IO) {
            fetchForSource(source)
        }
        if (fresh.isNotEmpty()) {
            val shuffled = fresh.distinctBy { it.title.lowercase(Locale.US) }.shuffled()
            synchronized(cacheLock) {
                cachedSource = source
                cachedItems = shuffled
                cachedAtMs = System.currentTimeMillis()
                nextIndex = 0
            }
            Log.i(TAG, "Cached ${shuffled.size} headlines for ${source.label}")
            return shuffled
        }
        return synchronized(cacheLock) { cachedItems }
    }

    suspend fun nextHeadline(source: NewsFeedSource): RotatedHeadline? {
        nextCached(source)?.let { return it }
        refresh(source, force = true)
        return nextCached(source)
    }

    private fun fetchForSource(source: NewsFeedSource): List<NewsItem> = when (source) {
        NewsFeedSource.BBC_WORLD -> fetchRss(URL_BBC_WORLD, NewsFeedSource.BBC_WORLD.shortLabel, 20)
        NewsFeedSource.BBC_TECH -> fetchRss(URL_BBC_TECH, NewsFeedSource.BBC_TECH.shortLabel, 20)
        NewsFeedSource.BBC_SPORT -> fetchRss(URL_BBC_SPORT, NewsFeedSource.BBC_SPORT.shortLabel, 20)
        NewsFeedSource.THAILAND -> fetchRss(URL_BANGKOK_POST, NewsFeedSource.THAILAND.shortLabel, 20)
        NewsFeedSource.HACKER_NEWS -> fetchHackerNews(12)
        NewsFeedSource.MIX -> buildList {
            addAll(fetchRss(URL_BBC_WORLD, NewsFeedSource.BBC_WORLD.shortLabel, 8))
            addAll(fetchRss(URL_BBC_TECH, NewsFeedSource.BBC_TECH.shortLabel, 6))
            addAll(fetchRss(URL_BBC_SPORT, NewsFeedSource.BBC_SPORT.shortLabel, 6))
            addAll(fetchHackerNews(6))
        }
    }

    private fun fetchRss(url: String, sourceLabel: String, limit: Int): List<NewsItem> {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "G1-Companion/2.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "RSS HTTP ${resp.code} for $url")
                    return emptyList()
                }
                val body = resp.body?.string().orEmpty()
                parseRss(body, sourceLabel, limit)
            }
        } catch (e: Exception) {
            Log.w(TAG, "RSS fetch failed for $url: ${e.message}")
            emptyList()
        }
    }

    private fun fetchHackerNews(limit: Int): List<NewsItem> {
        return try {
            val topReq = Request.Builder().url(URL_HN_TOP).build()
            val ids = client.newCall(topReq).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val arr = JSONArray(resp.body?.string().orEmpty())
                (0 until minOf(limit, arr.length())).map { arr.getInt(it) }
            }
            val items = mutableListOf<NewsItem>()
            for (id in ids) {
                val itemReq = Request.Builder().url(URL_HN_ITEM.format(id)).build()
                runCatching {
                    client.newCall(itemReq).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val obj = JSONObject(resp.body?.string().orEmpty())
                        val title = obj.optString("title").trim()
                        val score = obj.optInt("score", 0)
                        if (title.isNotBlank()) {
                            items.add(
                                NewsItem(
                                    title = title,
                                    source = NewsFeedSource.HACKER_NEWS.shortLabel,
                                    summary = if (score > 0) "$score points on Hacker News" else ""
                                )
                            )
                        }
                    }
                }
            }
            items
        } catch (e: Exception) {
            Log.w(TAG, "Hacker News fetch failed: ${e.message}")
            emptyList()
        }
    }
}

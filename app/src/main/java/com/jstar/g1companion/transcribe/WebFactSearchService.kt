package com.jstar.g1companion.transcribe

import android.util.Log
import com.jstar.g1companion.navigate.UserLocationDetails
import com.jstar.g1companion.navigate.WebPlaceSearchProtocol
import com.jstar.g1companion.utils.G1HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure, JVM unit-testable protocol helpers for live web fact search:
 * builds slim OpenAI Responses `web_search_preview` payloads, strips markdown/URLs
 * to keep G1 HUD replies fast and concise, and parses DuckDuckGo Instant Answer fallback.
 */
object WebFactSearchProtocol {

    private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]+)]\([^)]+\)""")
    private val RAW_URL_REGEX = Regex("""https?://\S+""")
    private val MULTI_SPACE_REGEX = Regex("""\s+""")

    fun buildResponsesRequestJson(
        query: String,
        location: UserLocationDetails?,
        todayIso: String
    ): JSONObject {
        val tool = JSONObject()
            .put("type", "web_search_preview")
            .put("search_context_size", "low")

        if (location != null && (!location.countryCode.isNullOrBlank() || !location.city.isNullOrBlank())) {
            val userLoc = JSONObject().put("type", "approximate")
            location.countryCode?.takeIf { it.length == 2 }?.let { userLoc.put("country", it.uppercase(Locale.US)) }
            location.city?.takeIf { it.isNotBlank() }?.let { userLoc.put("city", it) }
            tool.put("user_location", userLoc)
        }

        val locHint = listOfNotNull(location?.city, location?.countryCode)
            .takeIf { it.isNotEmpty() }
            ?.joinToString(", ")
            ?.let { " User location: $it." }
            ?: ""

        val prompt = """
            Today is $todayIso.$locHint
            Answer this query with up-to-date live facts: "$query"
            Rules:
            - Return 1 to 3 short, direct plain-text sentences (max ~80 words).
            - Include key numbers, dates, scores, or prices when relevant.
            - No markdown, no bullet lists, no URLs or citations.
        """.trimIndent()

        return JSONObject()
            .put("model", "gpt-4o-mini")
            .put("tools", JSONArray().put(tool))
            .put("input", prompt)
    }

    fun extractAndSlimAnswer(responseBody: String, maxChars: Int = 550): String? {
        val raw = WebPlaceSearchProtocol.extractOutputText(responseBody) ?: return null
        return slimPlainText(raw, maxChars)
    }

    /**
     * Pulls the top result titles/snippets out of DuckDuckGo's HTML page.
     *
     * This is the key-free fallback for live queries ("football scores", "bitcoin price"): the instant
     * API has no answer for them, but real snippets let the calling model summarise the facts itself.
     */
    fun parseDuckDuckGoHtml(html: String, maxResults: Int = 6, maxChars: Int = 700): String? {
        if (html.isBlank()) return null
        val titleRegex = Regex("""class="result__a"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
        val snippetRegex = Regex("""class="result__snippet"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
        val titles = titleRegex.findAll(html).map { stripHtml(it.groupValues[1]) }.filter { it.isNotBlank() }
        val snippets = snippetRegex.findAll(html).map { stripHtml(it.groupValues[1]) }.filter { it.isNotBlank() }
        val titleList = titles.toList()
        val snippetList = snippets.toList()
        val joined = (0 until minOf(titleList.size, maxResults))
            .map { i -> titleList[i] + if (i < snippetList.size) " - ${snippetList[i]}" else "" }
            .joinToString(". ")
        if (joined.isBlank()) return null
        return slimPlainText(joined, maxChars)
    }

    /**
     * Flattens a search result page to plain text: scripts/styles removed, tags stripped, entities
     * decoded and whitespace collapsed. The visible page text starts with the query echo, then the
     * actual results, which is what the model needs.
     */
    fun extractReadableText(html: String, maxChars: Int = 700): String? {
        if (html.isBlank()) return null
        val noScripts = html
            .replace(Regex("""<script[\s\S]*?</script>"""), " ")
            .replace(Regex("""<style[\s\S]*?</style>"""), " ")
            .replace(Regex("""<noscript[\s\S]*?</noscript>"""), " ")
        var plain = stripHtml(noScripts)
        if (plain.length < 40) return null
        // Skip the page chrome ("<query> - Brave Search ... Ask All Images News ... Goggles") so the
        // budget is spent on results rather than navigation labels.
        val goggle = plain.indexOf("Goggles")
        if (goggle in 0..300) plain = plain.substring(goggle + "Goggles".length).trim()
        return slimPlainText(plain, maxChars)
    }

    /**
     * Extracts the first external organic HTTP(S) result URL from Brave Search HTML so we can
     * fetch real page content (tables, scores, articles) when snippets alone only have titles.
     */
    fun extractTopBraveUrl(html: String): String? {
        if (html.isBlank()) return null
        val hrefRegex = Regex("""href="(https?://[^"]+)"""")
        for (match in hrefRegex.findAll(html)) {
            val url = match.groupValues[1]
            val lower = url.lowercase(Locale.US)
            if (lower.contains("brave.com") ||
                lower.contains("bravesearch") ||
                lower.contains("cdn.search.brave") ||
                lower.contains("w3.org") ||
                lower.contains("schema.org") ||
                lower.contains("youtube.com") ||
                lower.contains("youtu.be") ||
                lower.contains("facebook.com") ||
                lower.contains("instagram.com") ||
                lower.contains("twitter.com") ||
                lower.contains("x.com") ||
                lower.endsWith(".css") ||
                lower.endsWith(".js") ||
                lower.endsWith(".png") ||
                lower.endsWith(".svg") ||
                lower.endsWith(".ico")
            ) {
                continue
            }
            return url
        }
        return null
    }

    /**
     * Maps common football/sports standings queries to ESPN's free, key-free public standings API
     * so live league table questions return exact teams and points in <300 ms.
     */
    fun resolveEspnStandingsEndpoint(query: String): Pair<String, String>? {
        val q = query.lowercase(Locale.US)
        val asksStandings = q.contains("table") || q.contains("standing") || q.contains("top of") ||
            q.contains("leader") || q.contains("first place") || q.contains("1st") ||
            q.contains("points") || q.contains("ranking") || q.contains("right now") || q.contains("current")
        if (!asksStandings) return null
        return when {
            q.contains("premier league") || q.contains("epl") || (q.contains("football") && q.contains("league") && !q.contains("champions") && !q.contains("la liga") && !q.contains("bundesliga") && !q.contains("serie a") && !q.contains("championship")) ->
                "Premier League" to "https://site.api.espn.com/apis/v2/sports/soccer/eng.1/standings"
            q.contains("championship") && (q.contains("efl") || q.contains("english") || q.contains("football")) ->
                "EFL Championship" to "https://site.api.espn.com/apis/v2/sports/soccer/eng.2/standings"
            q.contains("champions league") || q.contains("ucl") ->
                "UEFA Champions League" to "https://site.api.espn.com/apis/v2/sports/soccer/uefa.champions/standings"
            q.contains("la liga") ->
                "La Liga" to "https://site.api.espn.com/apis/v2/sports/soccer/esp.1/standings"
            q.contains("bundesliga") ->
                "Bundesliga" to "https://site.api.espn.com/apis/v2/sports/soccer/ger.1/standings"
            q.contains("serie a") ->
                "Serie A" to "https://site.api.espn.com/apis/v2/sports/soccer/ita.1/standings"
            q.contains("ligue 1") ->
                "Ligue 1" to "https://site.api.espn.com/apis/v2/sports/soccer/fra.1/standings"
            else -> null
        }
    }

    /** Parses ESPN's public standings JSON into a compact top-6 summary string. */
    fun parseEspnStandingsJson(leagueName: String, jsonBody: String, topN: Int = 6): String? {
        return runCatching {
            val root = JSONObject(jsonBody)
            val children = root.optJSONArray("children") ?: return null
            if (children.length() == 0) return null
            val standings = children.getJSONObject(0).optJSONObject("standings") ?: return null
            val entries = standings.optJSONArray("entries") ?: return null
            if (entries.length() == 0) return null

            val rows = mutableListOf<String>()
            val count = minOf(entries.length(), topN)
            for (i in 0 until count) {
                val entry = entries.getJSONObject(i)
                val team = entry.optJSONObject("team")?.optString("displayName").orEmpty().trim()
                if (team.isEmpty()) continue
                val stats = entry.optJSONArray("stats")
                var points = ""
                var played = ""
                var gd = ""
                if (stats != null) {
                    for (j in 0 until stats.length()) {
                        val st = stats.getJSONObject(j)
                        when (st.optString("name")) {
                            "points" -> points = st.optString("displayValue")
                            "gamesPlayed" -> played = st.optString("displayValue")
                            "pointDifferential" -> gd = st.optString("displayValue")
                        }
                    }
                }
                val detail = buildList {
                    if (points.isNotBlank()) add("$points pts")
                    if (played.isNotBlank()) add("$played played")
                    if (gd.isNotBlank()) add("GD $gd")
                }.joinToString(", ")
                rows.add("${i + 1}. $team" + if (detail.isNotBlank()) " ($detail)" else "")
            }
            if (rows.isEmpty()) null else "$leagueName standings: ${rows.joinToString("; ")}."
        }.getOrNull()
    }

    /** Removes tags and the common HTML entities from one result fragment. */
    private fun stripHtml(fragment: String): String = fragment
        .replace(Regex("""<[^>]+>"""), " ")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#x27;", "'")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace(MULTI_SPACE_REGEX, " ")
        .trim()

    fun parseDuckDuckGoFallback(jsonBody: String, maxChars: Int = 450): String? {
        val root = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return null
        val answer = root.optString("Answer", "").trim()
        if (answer.isNotEmpty()) return slimPlainText(answer, maxChars)

        val abstractText = root.optString("AbstractText", "").trim()
        if (abstractText.isNotEmpty()) return slimPlainText(abstractText, maxChars)

        val related = root.optJSONArray("RelatedTopics") ?: return null
        for (i in 0 until related.length()) {
            val item = related.optJSONObject(i) ?: continue
            val text = item.optString("Text", "").trim()
            if (text.isNotEmpty()) return slimPlainText(text, maxChars)
        }
        return null
    }

    fun slimPlainText(text: String, maxChars: Int = 550): String? {
        val cleaned = text
            .replace(MARKDOWN_LINK_REGEX, "$1")
            .replace(RAW_URL_REGEX, "")
            .replace("**", "")
            .replace("__", "")
            .replace("`", "")
            .replace(MULTI_SPACE_REGEX, " ")
            .replace(" ()", "")
            .trim()

        if (cleaned.isEmpty()) return null
        if (cleaned.length <= maxChars) return cleaned

        val clipped = cleaned.substring(0, maxChars).trimEnd()
        val lastSentenceEnd = maxOf(clipped.lastIndexOf(". "), clipped.lastIndexOf("! "), clipped.lastIndexOf("? "))
        return if (lastSentenceEnd >= maxChars / 2) {
            clipped.substring(0, lastSentenceEnd + 1).trim()
        } else {
            val lastSpace = clipped.lastIndexOf(' ')
            (if (lastSpace > maxChars / 2) clipped.substring(0, lastSpace) else clipped).trimEnd() + "..."
        }
    }

    fun formatToolOutputJson(query: String, answer: String?, source: String): String {
        val obj = JSONObject()
            .put("query", query)
            .put("source", source)
        if (!answer.isNullOrBlank()) {
            obj.put("answer", answer)
        } else {
            obj.put("error", "No live search result found for this query.")
        }
        return obj.toString()
    }

    /**
     * Heuristic for pre-grounding live-fact questions in a single LLM request (avoids 2-round
     * tool-call latency and anonymous free-tier per-IP rate limits).
     */
    fun looksLikeLiveQuery(text: String): Boolean {
        val q = text.lowercase(Locale.US)
        val keywords = listOf(
            "weather", "temperature", "forecast", "rain",
            "premier league", "champions league", "la liga", "bundesliga", "serie a", "ligue 1",
            "standing", "table", "top of", "leaderboard", "score", "match", "fixture", "who won",
            "price", "bitcoin", "stock", "exchange rate",
            "news", "headline", "today", "right now", "currently", "latest", "this week"
        )
        return keywords.any { q.contains(it) }
    }
}

/**
 * Modular live web fact search service for the Realtime AI Assistant.
 * Primary: OpenAI Responses API `web_search_preview` (fast `low` context, live web).
 * Fallback: DuckDuckGo Instant Answer API (free, no extra API key required).
 */
class WebFactSearchService {

    companion object {
        private const val TAG = "WebFactSearchService"
        private const val OPENAI_RESPONSES_URL = "https://api.openai.com/v1/responses"
        private const val DDG_INSTANT_URL = "https://api.duckduckgo.com/"
        private const val DDG_HTML_URL = "https://html.duckduckgo.com/html/"
        private const val BRAVE_SEARCH_URL = "https://search.brave.com/search?q="
        private const val JINA_READER_PREFIX = "https://r.jina.ai/"
        /** Brave (and most search pages) reject non-browser agents. */
        private const val BROWSER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
        private const val USER_AGENT = "G1Companion/1.4 (Android; Even Realities G1)"

        private val httpClient: OkHttpClient by lazy {
            G1HttpClient.client(connectSec = 6, readSec = 12)
        }
    }

    /** Remembers an exhausted/invalid OpenAI key so we don't burn 7 s on HTTP 429/401 every search. */
    @Volatile
    private var skippedOpenAiKey: String? = null

    suspend fun search(
        query: String,
        location: UserLocationDetails?,
        apiKey: String
    ): String = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            return@withContext WebFactSearchProtocol.formatToolOutputJson(cleanQuery, null, "none")
        }

        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val trimmedKey = apiKey.trim()

        // Fast, key-free structured sports standings (exact table, points, GD in <300 ms).
        val sportsEndpoint = WebFactSearchProtocol.resolveEspnStandingsEndpoint(cleanQuery)
        if (sportsEndpoint != null) {
            val standings = fetchEspnStandings(sportsEndpoint.first, sportsEndpoint.second)
            if (!standings.isNullOrBlank()) {
                return@withContext WebFactSearchProtocol.formatToolOutputJson(cleanQuery, standings, "espn_standings")
            }
        }

        if (trimmedKey.isNotEmpty() && trimmedKey != "KEY_NOT_FOUND" && trimmedKey != skippedOpenAiKey) {
            val openAiAnswer = searchOpenAiWeb(cleanQuery, location, todayIso, trimmedKey)
            if (!openAiAnswer.isNullOrBlank()) {
                return@withContext WebFactSearchProtocol.formatToolOutputJson(cleanQuery, openAiAnswer, "openai_web_search")
            }
        }

        val ddgAnswer = searchDuckDuckGo(cleanQuery)
        if (!ddgAnswer.isNullOrBlank()) {
            return@withContext WebFactSearchProtocol.formatToolOutputJson(cleanQuery, ddgAnswer, "duckduckgo")
        }

        // Key-free web search via Brave HTML + optional top-page reader (r.jina.ai) so live
        // questions get real page content instead of bare result titles/links.
        val snippets = searchBraveHtmlWithPageRead(cleanQuery) ?: searchDuckDuckGoHtml(cleanQuery)
        if (!snippets.isNullOrBlank()) {
            return@withContext WebFactSearchProtocol.formatToolOutputJson(cleanQuery, snippets, "web")
        }

        WebFactSearchProtocol.formatToolOutputJson(cleanQuery, null, "none")
    }

    private fun fetchEspnStandings(leagueName: String, url: String): String? {
        return try {
            val request = Request.Builder()
                .url(url)
                .addHeader("User-Agent", USER_AGENT)
                .get()
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                val parsed = WebFactSearchProtocol.parseEspnStandingsJson(leagueName, body)
                Log.i(TAG, "ESPN standings '$leagueName' -> ${parsed?.length ?: 0} chars")
                parsed
            }
        } catch (e: Exception) {
            Log.w(TAG, "ESPN standings failed: ${e.message}")
            null
        }
    }

    /**
     * Key-free web search via Brave's HTML page plus Jina Reader (`r.jina.ai`) on the top organic
     * result when needed, so the model gets real facts instead of bare page titles.
     */
    private fun searchBraveHtmlWithPageRead(query: String): String? {
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val request = Request.Builder()
                .url("$BRAVE_SEARCH_URL$encoded")
                .addHeader("User-Agent", BROWSER_AGENT)
                .addHeader("Accept-Language", "en-GB,en;q=0.9")
                .get()
                .build()

            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "Brave HTML HTTP ${resp.code}")
                    return null
                }
                val body = resp.body?.string().orEmpty()
                val slim = WebFactSearchProtocol.extractReadableText(body, maxChars = 900)
                val topUrl = WebFactSearchProtocol.extractTopBraveUrl(body)
                val pageExcerpt = if (!topUrl.isNullOrBlank()) fetchJinaPageExcerpt(topUrl) else null
                val combined = listOfNotNull(slim, pageExcerpt).joinToString(" | ")
                Log.i(TAG, "Brave+Reader '$query' -> snippet=${slim?.length ?: 0}, page=${pageExcerpt?.length ?: 0} chars")
                combined.ifBlank { null }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Brave search failed: ${e.message}")
            null
        }
    }

    private fun fetchJinaPageExcerpt(targetUrl: String): String? {
        return try {
            val request = Request.Builder()
                .url("$JINA_READER_PREFIX$targetUrl")
                .addHeader("User-Agent", USER_AGENT)
                .addHeader("X-Return-Format", "text")
                .get()
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                // Skip leading site-navigation menus by taking a dense slice of readable text.
                WebFactSearchProtocol.slimPlainText(body, maxChars = 900)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Jina reader failed for $targetUrl: ${e.message}")
            null
        }
    }

    private fun searchOpenAiWeb(
        query: String,
        location: UserLocationDetails?,
        todayIso: String,
        apiKey: String
    ): String? {
        return try {
            val payload = WebFactSearchProtocol.buildResponsesRequestJson(query, location, todayIso)
            val request = Request.Builder()
                .url(OPENAI_RESPONSES_URL)
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.w(TAG, "OpenAI web search HTTP ${resp.code}: ${body.take(200)}")
                    if (resp.code == 401 || (resp.code == 429 && body.contains("insufficient_quota", ignoreCase = true))) {
                        skippedOpenAiKey = apiKey
                    }
                    return null
                }
                val slim = WebFactSearchProtocol.extractAndSlimAnswer(body)
                Log.i(TAG, "OpenAI web search '$query' -> ${slim?.length ?: 0} chars")
                slim
            }
        } catch (e: Exception) {
            Log.w(TAG, "OpenAI web search failed: ${e.message}")
            null
        }
    }

    private fun searchDuckDuckGo(query: String): String? {
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "$DDG_INSTANT_URL?q=$encoded&format=json&no_html=1&skip_disambig=1"
            val request = Request.Builder()
                .url(url)
                .addHeader("User-Agent", USER_AGENT)
                .get()
                .build()

            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "DuckDuckGo HTTP ${resp.code}")
                    return null
                }
                val body = resp.body?.string().orEmpty()
                val slim = WebFactSearchProtocol.parseDuckDuckGoFallback(body)
                Log.i(TAG, "DuckDuckGo fallback '$query' -> ${slim?.length ?: 0} chars")
                slim
            }
        } catch (e: Exception) {
            Log.w(TAG, "DuckDuckGo fallback failed: ${e.message}")
            null
        }
    }

    /** Secondary key-free search: DuckDuckGo's HTML page (403s on some networks). */
    private fun searchDuckDuckGoHtml(query: String): String? {
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val request = Request.Builder()
                .url("$DDG_HTML_URL?q=$encoded&kl=wt-wt")
                .addHeader("User-Agent", BROWSER_AGENT)
                .get()
                .build()

            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "DuckDuckGo HTML HTTP ${resp.code}")
                    return null
                }
                val body = resp.body?.string().orEmpty()
                val slim = WebFactSearchProtocol.parseDuckDuckGoHtml(body)
                Log.i(TAG, "DuckDuckGo HTML '$query' -> ${slim?.length ?: 0} chars")
                slim
            }
        } catch (e: Exception) {
            Log.w(TAG, "DuckDuckGo HTML failed: ${e.message}")
            null
        }
    }
}

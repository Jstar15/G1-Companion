package com.example.fahrplan.transcribe

import android.util.Log
import com.example.fahrplan.navigate.UserLocationDetails
import com.example.fahrplan.navigate.WebPlaceSearchProtocol
import com.example.fahrplan.utils.SafeProxySelector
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
import java.util.concurrent.TimeUnit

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
        private const val USER_AGENT = "G1Companion/1.4 (Android; Even Realities G1)"

        private val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .proxySelector(SafeProxySelector())
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(18, TimeUnit.SECONDS)
                .build()
        }
    }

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

        if (trimmedKey.isNotEmpty() && trimmedKey != "KEY_NOT_FOUND") {
            val openAiAnswer = searchOpenAiWeb(cleanQuery, location, todayIso, trimmedKey)
            if (!openAiAnswer.isNullOrBlank()) {
                return@withContext WebFactSearchProtocol.formatToolOutputJson(cleanQuery, openAiAnswer, "openai_web_search")
            }
        }

        val ddgAnswer = searchDuckDuckGo(cleanQuery)
        if (!ddgAnswer.isNullOrBlank()) {
            return@withContext WebFactSearchProtocol.formatToolOutputJson(cleanQuery, ddgAnswer, "duckduckgo")
        }

        WebFactSearchProtocol.formatToolOutputJson(cleanQuery, null, "none")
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
}

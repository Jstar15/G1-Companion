package com.jstar.g1companion.youtube

import android.util.Log
import com.jstar.g1companion.ui2.data.TelepromptLayout
import com.jstar.g1companion.utils.G1HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Key-free YouTube search & timestamped caption client using YouTube's public InnerTube endpoints
 * (the same mechanism used by NewPipe / yt-dlp — no API key and no fragile third-party proxy).
 */
class YouTubeInnerTubeClient(
    private val httpClient: OkHttpClient = G1HttpClient.oneShot()
) {
    companion object {
        private const val TAG = "YouTubeInnerTube"
        private const val SEARCH_URL = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false"
        private const val PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val WEB_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val ANDROID_UA =
            "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"
    }

    /** Searches YouTube videos, or fetches the next page when [continuationToken] is supplied. */
    suspend fun search(
        query: String,
        continuationToken: String? = null
    ): Result<YouTubeSearchPage> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().apply {
                put(
                    "context",
                    JSONObject().put(
                        "client",
                        JSONObject()
                            .put("clientName", "WEB")
                            .put("clientVersion", "2.20250101.00.00")
                            .put("hl", "en")
                            .put("gl", "US")
                    )
                )
                if (!continuationToken.isNullOrBlank()) {
                    put("continuation", continuationToken)
                } else {
                    put("query", query.trim())
                }
            }
            val req = Request.Builder()
                .url(SEARCH_URL)
                .header("User-Agent", WEB_UA)
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("YouTube search failed (HTTP ${resp.code})")
                }
                val body = resp.body?.string().orEmpty()
                YouTubeParsers.parseSearchResponse(body)
            }
        }.onFailure { Log.w(TAG, "Search failed: ${it.message}") }
    }

    /** Fetches available caption tracks (manual + auto-generated) for [videoId]. */
    suspend fun fetchCaptionTracks(videoId: String): Result<List<YouTubeCaptionTrack>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val clients = listOf(
                    Triple("ANDROID", "20.10.38", ANDROID_UA),
                    Triple("IOS", "20.10.4", "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_2 like Mac OS X)"),
                    Triple("WEB", "2.20250101.00.00", WEB_UA)
                )
                var lastErr: String? = null
                for ((clientName, clientVersion, ua) in clients) {
                    val clientObj = JSONObject()
                        .put("clientName", clientName)
                        .put("clientVersion", clientVersion)
                        .put("hl", "en")
                        .put("gl", "US")
                    if (clientName == "ANDROID") clientObj.put("androidSdkVersion", 34)
                    val payload = JSONObject()
                        .put("context", JSONObject().put("client", clientObj))
                        .put("videoId", videoId)
                    val req = Request.Builder()
                        .url(PLAYER_URL)
                        .header("User-Agent", ua)
                        .post(payload.toString().toRequestBody(JSON_MEDIA))
                        .build()
                    val tracks = runCatching {
                        httpClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) {
                                lastErr = "HTTP ${resp.code}"
                                return@use emptyList()
                            }
                            YouTubeParsers.parseCaptionTracks(resp.body?.string().orEmpty())
                        }
                    }.getOrElse {
                        lastErr = it.message
                        emptyList()
                    }
                    if (tracks.isNotEmpty()) return@runCatching tracks
                }
                if (lastErr != null) {
                    Log.w(TAG, "No caption tracks for $videoId (lastErr=$lastErr)")
                }
                emptyList()
            }
        }

    /** Downloads and parses the timestamped transcript cues for [track]. */
    suspend fun fetchTranscript(track: YouTubeCaptionTrack): Result<List<YouTubeCue>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(track.baseUrl)
                    .header("User-Agent", WEB_UA)
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        error("Failed to download captions (HTTP ${resp.code})")
                    }
                    val xml = resp.body?.string().orEmpty()
                    val raw = YouTubeParsers.parseTimedTextXml(xml)
                    YouTubeParsers.normalizeCuesForGlasses(raw)
                }
            }.onFailure { Log.w(TAG, "Caption fetch failed: ${it.message}") }
        }
}

/**
 * Pure JVM-testable JSON/XML parsers and timing helpers for YouTube InnerTube search & captions.
 */
object YouTubeParsers {

    fun parseSearchResponse(json: String): YouTubeSearchPage {
        if (json.isBlank()) return YouTubeSearchPage(emptyList(), null)
        val root = JSONObject(json)
        val videos = ArrayList<YouTubeVideo>()
        val seenIds = HashSet<String>()
        var continuation: String? = null

        fun readRuns(obj: JSONObject?): String {
            if (obj == null) return ""
            val simple = obj.optString("simpleText")
            if (simple.isNotBlank()) return simple
            val runs = obj.optJSONArray("runs") ?: return ""
            val sb = StringBuilder()
            for (i in 0 until runs.length()) {
                sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
            }
            return sb.toString()
        }

        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> {
                    val vr = node.optJSONObject("videoRenderer")
                    if (vr != null) {
                        val id = vr.optString("videoId")
                        if (id.isNotBlank() && seenIds.add(id)) {
                            val title = readRuns(vr.optJSONObject("title")).trim()
                            val channel = readRuns(
                                vr.optJSONObject("ownerText") ?: vr.optJSONObject("longBylineText")
                            ).trim()
                            val duration = readRuns(vr.optJSONObject("lengthText")).trim()
                            val views = readRuns(vr.optJSONObject("shortViewCountText")).trim()
                            // Skip live streams without a finite duration
                            if (title.isNotBlank() && duration.isNotBlank()) {
                                videos.add(YouTubeVideo(id, title, channel, duration, views))
                            }
                        }
                    }
                    if (continuation == null) {
                        val cmd = node.optJSONObject("continuationCommand")
                        val token = cmd?.optString("token")
                        if (!token.isNullOrBlank()) continuation = token
                    }
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        walk(node.opt(keys.next()))
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        walk(node.opt(i))
                    }
                }
            }
        }

        walk(root)
        return YouTubeSearchPage(videos, continuation)
    }

    fun parseCaptionTracks(json: String): List<YouTubeCaptionTrack> {
        if (json.isBlank()) return emptyList()
        val root = JSONObject(json)
        val arr = root.optJSONObject("captions")
            ?.optJSONObject("playerCaptionsTracklistRenderer")
            ?.optJSONArray("captionTracks")
            ?: return emptyList()
        val out = ArrayList<YouTubeCaptionTrack>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val baseUrl = o.optString("baseUrl")
            if (baseUrl.isBlank()) continue
            val lang = o.optString("languageCode", "en")
            val kind = o.optString("kind", "")
            val nameObj = o.optJSONObject("name")
            val name = nameObj?.optString("simpleText")?.takeIf { it.isNotBlank() }
                ?: nameObj?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                ?: lang.uppercase(Locale.US)
            out.add(
                YouTubeCaptionTrack(
                    languageCode = lang,
                    name = name,
                    isAutoGenerated = kind.equals("asr", ignoreCase = true),
                    baseUrl = baseUrl
                )
            )
        }
        return out
    }

    /** Picks the best default track: prefers manual captions over ASR in [preferredLang] (default English). */
    fun selectBestTrack(
        tracks: List<YouTubeCaptionTrack>,
        preferredLang: String = "en"
    ): YouTubeCaptionTrack? {
        if (tracks.isEmpty()) return null
        val pref = preferredLang.lowercase(Locale.US).take(2)
        return tracks.firstOrNull { !it.isAutoGenerated && it.languageCode.lowercase(Locale.US).startsWith(pref) }
            ?: tracks.firstOrNull { it.languageCode.lowercase(Locale.US).startsWith(pref) }
            ?: tracks.firstOrNull { !it.isAutoGenerated }
            ?: tracks.first()
    }

    private val P_TAG_REGEX = Regex("""<p\b([^>]*)>(.*?)</p>""", setOf(RegexOption.DOT_MATCHES_ALL))
    private val TEXT_TAG_REGEX = Regex("""<text\b([^>]*)>(.*?)</text>""", setOf(RegexOption.DOT_MATCHES_ALL))
    private val ATTR_T = Regex("""\bt="(\d+)"""")
    private val ATTR_D = Regex("""\bd="(\d+)"""")
    private val ATTR_START = Regex("""\bstart="([\d.]+)"""")
    private val ATTR_DUR = Regex("""\bdur="([\d.]+)"""")
    private val STRIP_TAGS = Regex("""<[^>]+>""")
    private val MULTI_SPACE = Regex("""\s+""")

    /**
     * Parses YouTube timedtext XML in both format 3 (`<p t="ms" d="ms">` with optional `<s>` word
     * spans) and legacy format (`<text start="sec" dur="sec">`).
     */
    fun parseTimedTextXml(xml: String): List<YouTubeCue> {
        if (xml.isBlank()) return emptyList()
        val cues = ArrayList<YouTubeCue>()

        for (m in P_TAG_REGEX.findAll(xml)) {
            val attrs = m.groupValues[1]
            val startMs = ATTR_T.find(attrs)?.groupValues?.get(1)?.toLongOrNull() ?: continue
            val durMs = ATTR_D.find(attrs)?.groupValues?.get(1)?.toLongOrNull() ?: 3_000L
            val inner = m.groupValues[2]
            val clean = cleanCaptionText(inner)
            if (clean.isNotEmpty()) {
                cues.add(YouTubeCue(startMs, durMs.coerceAtLeast(300L), clean))
            }
        }

        if (cues.isEmpty()) {
            for (m in TEXT_TAG_REGEX.findAll(xml)) {
                val attrs = m.groupValues[1]
                val startSec = ATTR_START.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
                val durSec = ATTR_DUR.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: 3.0
                val clean = cleanCaptionText(m.groupValues[2])
                if (clean.isNotEmpty()) {
                    cues.add(YouTubeCue((startSec * 1000.0).toLong(), (durSec * 1000.0).toLong().coerceAtLeast(300L), clean))
                }
            }
        }

        return cues.sortedBy { it.startMs }
    }

    /**
     * Merges tiny ASR sub-fragments (< 1.5s or < 24 chars) into comfortable, timestamp-preserving
     * cues (~65–110 chars) so the glasses flip cleanly without flashing 1-word bursts.
     */
    fun normalizeCuesForGlasses(raw: List<YouTubeCue>, maxCueChars: Int = 110): List<YouTubeCue> {
        if (raw.isEmpty()) return emptyList()
        val merged = ArrayList<YouTubeCue>(raw.size)
        var curStart = raw[0].startMs
        var curEnd = raw[0].startMs + raw[0].durationMs
        val buf = StringBuilder(raw[0].text)

        for (i in 1 until raw.size) {
            val next = raw[i]
            val gapMs = next.startMs - curEnd
            val combinedLen = buf.length + 1 + next.text.length
            val curText = buf.toString()
            val endsSentence = curText.endsWith(".") || curText.endsWith("?") || curText.endsWith("!")
            val shouldMerge = !endsSentence &&
                gapMs <= 900L &&
                combinedLen <= maxCueChars &&
                (buf.length < 48 || (curEnd - curStart) < 2_200L)

            if (shouldMerge) {
                buf.append(' ').append(next.text)
                curEnd = maxOf(curEnd, next.startMs + next.durationMs)
            } else {
                merged.add(YouTubeCue(curStart, (curEnd - curStart).coerceAtLeast(500L), buf.toString()))
                curStart = next.startMs
                curEnd = next.startMs + next.durationMs
                buf.clear()
                buf.append(next.text)
            }
        }
        if (buf.isNotEmpty()) {
            merged.add(YouTubeCue(curStart, (curEnd - curStart).coerceAtLeast(500L), buf.toString()))
        }
        return merged
    }

    /**
     * Splits any cue that wraps beyond [maxLinesPerPage] lines at [charsPerLine] into consecutive
     * proportionally-timed sub-cues so no word or trailing character is ever clipped off the bottom
     * of the 5-line G1 lens display (defaults to 4 lines/page, keeping row 5 as a safety buffer).
     */
    fun paginateCuesForLens(
        cues: List<YouTubeCue>,
        charsPerLine: Int,
        maxLinesPerPage: Int = 4
    ): List<YouTubeCue> {
        if (cues.isEmpty()) return emptyList()
        val limit = maxLinesPerPage.coerceIn(2, TelepromptLayout.VISIBLE_LENS_LINES)
        val out = ArrayList<YouTubeCue>(cues.size)
        for (cue in cues) {
            val wrapped = TelepromptLayout.wrapLines(cue.text, charsPerLine)
            if (wrapped.size <= limit) {
                out.add(cue)
            } else {
                val pages = wrapped.chunked(limit)
                val totalChars = pages.sumOf { p -> p.sumOf { it.length }.coerceAtLeast(1) }.toDouble()
                var offsetMs = 0L
                pages.forEachIndexed { idx, pageLines ->
                    val pageText = pageLines.joinToString(" ")
                    val pageChars = pageLines.sumOf { it.length }.coerceAtLeast(1)
                    val durMs = if (idx == pages.lastIndex) {
                        (cue.durationMs - offsetMs).coerceAtLeast(500L)
                    } else {
                        ((cue.durationMs * (pageChars / totalChars)).toLong()).coerceAtLeast(500L)
                    }
                    out.add(YouTubeCue(cue.startMs + offsetMs, durMs, pageText))
                    offsetMs += durMs
                }
            }
        }
        return out
    }

    /** Returns the cue index active at [positionMs] (binary search). */
    fun cueIndexAt(cues: List<YouTubeCue>, positionMs: Long): Int {
        if (cues.isEmpty()) return 0
        var lo = 0
        var hi = cues.lastIndex
        var ans = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].startMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    /** Formats a single cue into a 5-line optical-width-centered G1 Teleprompt window. */
    fun formatCueForLens(cue: YouTubeCue, charsPerLine: Int): String {
        val wrapped = TelepromptLayout.wrapLines(cue.text, charsPerLine)
        return TelepromptLayout.formatLensWindow(
            lines = wrapped,
            startLine = 0,
            charsPerLine = charsPerLine
        )
    }

    /** Computes how long to hold [index] before swapping to `index + 1` at [speedMultiplier]. */
    fun holdMillisForCue(cues: List<YouTubeCue>, index: Int, speedMultiplier: Float): Long {
        val cue = cues.getOrNull(index) ?: return 2_000L
        val next = cues.getOrNull(index + 1)
        val rawMs = if (next != null) {
            (next.startMs - cue.startMs).coerceIn(650L, 12_000L)
        } else {
            cue.durationMs.coerceIn(1_500L, 8_000L)
        }
        val safeSpeed = speedMultiplier.coerceIn(0.5f, 2.5f)
        return (rawMs / safeSpeed).toLong().coerceAtLeast(500L)
    }

    fun formatTimestamp(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }

    fun decodeHtmlEntities(input: String): String = input
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&#x27;", "'")
        .replace("&nbsp;", " ")
        .replace(Regex("&#(\\d+);")) { m ->
            m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
        }

    private fun cleanCaptionText(raw: String): String {
        val stripped = STRIP_TAGS.replace(raw, "")
        val decoded = decodeHtmlEntities(stripped)
        return MULTI_SPACE.replace(decoded, " ").trim()
    }
}

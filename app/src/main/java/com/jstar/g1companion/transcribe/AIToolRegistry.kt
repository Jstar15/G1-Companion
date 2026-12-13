package com.jstar.g1companion.transcribe

import org.json.JSONArray
import org.json.JSONObject

/**
 * Typed actions that the Realtime AI Assistant can invoke via OpenAI function calling.
 */
sealed class AIToolCall {
    data class SearchWeb(
        val query: String
    ) : AIToolCall()

    data class FindPlace(
        val query: String,
        val mode: String = "walking"
    ) : AIToolCall()

    data class StartNavigation(
        val destination: String,
        val mode: String = "walking",
        val mapsUrl: String? = null
    ) : AIToolCall()

    data class OpenLiveTranslation(
        val sourceLanguage: String? = null,
        val targetLanguage: String? = null
    ) : AIToolCall()

    data object OpenTranscribe : AIToolCall()
}

/**
 * Pure, JVM unit-testable schema builder and parser for Realtime AI Assistant tool calls.
 */
object AIToolRegistry {

    const val TOOL_SEARCH_WEB = "search_web"
    const val TOOL_FIND_PLACE = "find_place"
    const val TOOL_START_NAVIGATION = "start_navigation"
    const val TOOL_OPEN_LIVE_TRANSLATION = "open_live_translation"
    const val TOOL_OPEN_TRANSCRIBE = "open_transcribe"

    fun buildToolsJson(): JSONArray = JSONArray().apply {
        put(
            JSONObject()
                .put("type", "function")
                .put("name", TOOL_SEARCH_WEB)
                .put(
                    "description",
                    "Search the live web for up-to-date facts, news, weather, sports scores, stock/crypto prices, release dates, current events, or anything you are not 100% certain about. Returns a slim factual summary."
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject()
                                .put(
                                    "query",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("description", "Focused web search query (e.g. 'Nottingham weather today', 'Arsenal match result', 'Bitcoin price USD', 'latest AI news').")
                                )
                        )
                        .put("required", JSONArray(listOf("query")))
                )
        )

        put(
            JSONObject()
                .put("type", "function")
                .put("name", TOOL_FIND_PLACE)
                .put(
                    "description",
                    "Look up nearby places, distance, walking/driving ETA, and coordinates using the user's live phone GPS. Does NOT open Google Maps. Use when the user asks where something is, what's nearest, or how far away a place is."
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject()
                                .put(
                                    "query",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("description", "Place name, business, or address to search near the user (e.g. 'Pizza Hut', 'Siam Paragon', 'pharmacy').")
                                )
                                .put(
                                    "mode",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("enum", JSONArray(listOf("walking", "driving", "bicycling")))
                                        .put("description", "Travel mode for ETA estimate. Defaults to walking.")
                                )
                        )
                        .put("required", JSONArray(listOf("query")))
                )
        )

        put(
            JSONObject()
                .put("type", "function")
                .put("name", TOOL_START_NAVIGATION)
                .put(
                    "description",
                    "Launch Google Maps and immediately auto-start turn-by-turn navigation on the phone and G1 glasses. ONLY call when the user explicitly asks to navigate or get directions (e.g. 'take me to Pizza Hut', 'drive to the airport'). Pass lat and lon from find_place if available."
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject()
                                .put(
                                    "destination",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("description", "Full specific place name + street address + city/postcode (e.g. 'Pizza Hut, Mansfield Road, Sherwood, Nottingham NG5 2FR') so Google Maps matches the exact branch.")
                                )
                                .put(
                                    "mode",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("enum", JSONArray(listOf("walking", "driving", "bicycling")))
                                        .put("description", "Travel mode: walking, driving, or bicycling. Match what the user asks (e.g. car/drive -> driving, walk -> walking).")
                                )
                                .put(
                                    "maps_url",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("description", "Optional direct Google Maps URL (https://www.google.com/maps/...) if you have an exact link for the place.")
                                )
                        )
                        .put("required", JSONArray(listOf("destination")))
                )
        )

        put(
            JSONObject()
                .put("type", "function")
                .put("name", TOOL_OPEN_LIVE_TRANSLATION)
                .put(
                    "description",
                    "Open and start the Live Translation mode on the app and G1 glasses, optionally setting source and/or target languages."
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject()
                                .put(
                                    "source_language",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("description", "Optional spoken source language name or ISO code (e.g. 'Thai', 'th', 'English', 'en').")
                                )
                                .put(
                                    "target_language",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("description", "Optional target language name or ISO code (e.g. 'English', 'en', 'Spanish', 'es').")
                                )
                        )
                )
        )

        put(
            JSONObject()
                .put("type", "function")
                .put("name", TOOL_OPEN_TRANSCRIBE)
                .put(
                    "description",
                    "Open and start the Live Transcribe (captions) mode on the app and G1 glasses."
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "object")
                        .put("properties", JSONObject())
                )
        )
    }

/**
     * The same tool set in the shape `/chat/completions` expects.
     *
     * The realtime socket uses a flat `{type,name,description,parameters}` object; chat-completions
     * wraps each one in `function`. Converting here keeps a single source of truth for the tools.
     */
    fun buildChatCompletionsToolsJson(): JSONArray = JSONArray().apply {
        val realtimeTools = buildToolsJson()
        for (i in 0 until realtimeTools.length()) {
            val tool = realtimeTools.getJSONObject(i)
            put(
                JSONObject()
                    .put("type", "function")
                    .put(
                        "function",
                        JSONObject()
                            .put("name", tool.optString("name"))
                            .put("description", tool.optString("description"))
                            .put("parameters", tool.optJSONObject("parameters") ?: JSONObject())
                    )
            )
        }
    }

    fun parseToolCall(name: String, argumentsJson: String): AIToolCall? {
        val args = runCatching {
            if (argumentsJson.isBlank()) JSONObject() else JSONObject(argumentsJson)
        }.getOrElse { JSONObject() }

        return when (name.trim()) {
            TOOL_SEARCH_WEB -> {
                val query = args.optString("query", "").trim()
                if (query.isEmpty()) return null
                AIToolCall.SearchWeb(query = query)
            }
            TOOL_FIND_PLACE -> {
                val query = args.optString("query", "").trim()
                if (query.isEmpty()) return null
                AIToolCall.FindPlace(
                    query = query,
                    mode = normalizeMode(args.optString("mode", "walking"))
                )
            }
            TOOL_START_NAVIGATION -> {
                val dest = args.optString("destination", "").trim()
                val rawUrl = args.optString("maps_url", "").trim().takeIf {
                    it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
                }
                if (dest.isEmpty() && rawUrl == null) return null
                AIToolCall.StartNavigation(
                    destination = dest.ifEmpty { rawUrl.orEmpty() },
                    mode = normalizeMode(args.optString("mode", "walking")),
                    mapsUrl = rawUrl
                )
            }
            TOOL_OPEN_LIVE_TRANSLATION -> {
                val src = args.optString("source_language", "").trim().takeIf { it.isNotEmpty() && !it.equals("null", true) }
                val tgt = args.optString("target_language", "").trim().takeIf { it.isNotEmpty() && !it.equals("null", true) }
                AIToolCall.OpenLiveTranslation(sourceLanguage = src, targetLanguage = tgt)
            }
            TOOL_OPEN_TRANSCRIBE -> AIToolCall.OpenTranscribe
            else -> null
        }
    }

    fun normalizeMode(raw: String): String = when (raw.trim().lowercase()) {
        "driving", "drive", "car" -> "driving"
        "bicycling", "bike", "cycling", "bicycle" -> "bicycling"
        else -> "walking"
    }

    /**
     * Resolves a language name (e.g. "Thai", "Spanish") or ISO code (e.g. "th", "en-US")
     * against [supportedLanguages] (DisplayName -> ISO code map).
     */
    fun resolveLanguageCode(input: String?, supportedLanguages: Map<String, String>): String? {
        val raw = input?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val lower = raw.lowercase()
        val baseCode = lower.substringBefore('-')

        supportedLanguages.values.firstOrNull { it.equals(lower, ignoreCase = true) || it.equals(baseCode, ignoreCase = true) }
            ?.let { return it }

        supportedLanguages.entries.firstOrNull { it.key.equals(raw, ignoreCase = true) }
            ?.let { return it.value }

        supportedLanguages.entries.firstOrNull {
            it.key.lowercase().startsWith(lower) || lower.contains(it.key.lowercase())
        }?.let { return it.value }

        return null
    }

    fun toGoogleMapsModeCode(mode: String): String = when (mode.lowercase()) {
        "driving", "drive", "car" -> "d"
        "bicycling", "bike", "cycling", "bicycle" -> "b"
        else -> "w"
    }
}

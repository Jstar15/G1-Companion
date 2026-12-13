package com.jstar.g1companion.transcribe

import com.jstar.g1companion.navigate.GeoPoint
import com.jstar.g1companion.navigate.NearbyPlaceResult
import com.jstar.g1companion.navigate.PlaceResultFormatter
import com.jstar.g1companion.navigate.UserLocationDetails
import com.jstar.g1companion.navigate.WebPlaceSearchProtocol
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AIToolRegistryTest {

    private val sampleLanguages = mapOf(
        "Chinese" to "zh",
        "English" to "en",
        "Japanese" to "ja",
        "Spanish" to "es",
        "Thai" to "th"
    )

    @Test
    fun `buildToolsJson registers all five Realtime function tools`() {
        val tools = AIToolRegistry.buildToolsJson()
        assertEquals(5, tools.length())
        val names = (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }
        assertTrue(names.contains(AIToolRegistry.TOOL_SEARCH_WEB))
        assertTrue(names.contains(AIToolRegistry.TOOL_FIND_PLACE))
        assertTrue(names.contains(AIToolRegistry.TOOL_START_NAVIGATION))
        assertTrue(names.contains(AIToolRegistry.TOOL_OPEN_LIVE_TRANSLATION))
        assertTrue(names.contains(AIToolRegistry.TOOL_OPEN_TRANSCRIBE))
        for (i in 0 until tools.length()) {
            assertEquals("function", tools.getJSONObject(i).getString("type"))
        }
    }

    @Test
    fun `parseToolCall parses search_web, find_place, navigation with coords, translation, and transcribe`() {
        assertEquals(
            AIToolCall.SearchWeb("Nottingham weather today"),
            AIToolRegistry.parseToolCall("search_web", """{"query":"Nottingham weather today"}""")
        )
        assertNull(AIToolRegistry.parseToolCall("search_web", """{"query":"   "}"""))

        assertEquals(
            AIToolCall.FindPlace("Pizza Hut", "walking"),
            AIToolRegistry.parseToolCall("find_place", """{"query":"Pizza Hut"}""")
        )
        assertEquals(
            AIToolCall.FindPlace("Gas station", "driving"),
            AIToolRegistry.parseToolCall("find_place", """{"query":"Gas station","mode":"car"}""")
        )
        assertNull(AIToolRegistry.parseToolCall("find_place", """{"query":"  "}"""))

        assertEquals(
            AIToolCall.StartNavigation("Siam Paragon, Bangkok", "walking", "https://www.google.com/maps/dir/?api=1&destination=Siam+Paragon"),
            AIToolRegistry.parseToolCall(
                "start_navigation",
                """{"destination":"Siam Paragon, Bangkok","mode":"walking","maps_url":"https://www.google.com/maps/dir/?api=1&destination=Siam+Paragon"}"""
            )
        )
        assertEquals(
            AIToolCall.StartNavigation("Suvarnabhumi Airport", "driving", null),
            AIToolRegistry.parseToolCall("start_navigation", """{"destination":"Suvarnabhumi Airport","mode":"driving"}""")
        )
        assertNull(AIToolRegistry.parseToolCall("start_navigation", """{"destination":"   "}"""))

        assertEquals(
            AIToolCall.OpenLiveTranslation("Thai", "English"),
            AIToolRegistry.parseToolCall("open_live_translation", """{"source_language":"Thai","target_language":"English"}""")
        )
        assertEquals(
            AIToolCall.OpenLiveTranslation(null, "Spanish"),
            AIToolRegistry.parseToolCall("open_live_translation", """{"target_language":"Spanish"}""")
        )
        assertEquals(
            AIToolCall.OpenTranscribe,
            AIToolRegistry.parseToolCall("open_transcribe", "{}")
        )
        assertNull(AIToolRegistry.parseToolCall("unknown_tool", "{}"))
        assertNull(AIToolRegistry.parseToolCall("start_navigation", "not-valid-json"))
    }

    @Test
    fun `resolveLanguageCode and PlaceResultFormatter format distance, ETA, and JSON cleanly`() {
        assertEquals("th", AIToolRegistry.resolveLanguageCode("Thai", sampleLanguages))
        assertEquals("th", AIToolRegistry.resolveLanguageCode("th", sampleLanguages))
        assertEquals("en", AIToolRegistry.resolveLanguageCode("en-US", sampleLanguages))
        assertEquals("es", AIToolRegistry.resolveLanguageCode("spanish", sampleLanguages))
        assertEquals("zh", AIToolRegistry.resolveLanguageCode("Mandarin Chinese", sampleLanguages))
        assertNull(AIToolRegistry.resolveLanguageCode("Klingon", sampleLanguages))

        assertEquals("w", AIToolRegistry.toGoogleMapsModeCode("walking"))
        assertEquals("d", AIToolRegistry.toGoogleMapsModeCode("driving"))
        assertEquals("b", AIToolRegistry.toGoogleMapsModeCode("bicycling"))

        assertEquals("850 m", PlaceResultFormatter.formatDistance(850.0))
        assertEquals("2.4 km", PlaceResultFormatter.formatDistance(2400.0))
        assertEquals(10, PlaceResultFormatter.estimateEtaMinutes(810.0, "walking"))
        assertEquals(6, PlaceResultFormatter.estimateEtaMinutes(4000.0, "driving"))

        val json = JSONObject(
            PlaceResultFormatter.toToolOutputJson(
                query = "Pizza Hut",
                userLocation = GeoPoint(13.74, 100.53),
                results = listOf(
                    NearbyPlaceResult(
                        name = "Pizza Hut",
                        address = "Pizza Hut, Sukhumvit Rd, Bangkok",
                        point = GeoPoint(13.7466, 100.5347),
                        distanceMeters = 850.0,
                        etaMinutes = 10,
                        travelMode = "walking"
                    )
                ),
                travelMode = "walking"
            )
        )
        assertTrue(json.getBoolean("has_gps"))
        val first = json.getJSONArray("places").getJSONObject(0)
        assertEquals("Pizza Hut", first.getString("name"))
        assertEquals("850 m", first.getString("distance_text"))
        assertEquals(10, first.getInt("eta_min"))
        assertEquals(13.7466, first.getDouble("lat"), 0.0001)
    }

    @Test
    fun `WebPlaceSearchProtocol builds valid Responses API payload and extracts output text`() {
        val loc = UserLocationDetails(
            point = GeoPoint(52.98576, -1.15245),
            fullAddress = "3 Edingley Square, Nottingham NG5 3DU, UK",
            city = "Nottingham",
            countryCode = "GB"
        )
        val req = WebPlaceSearchProtocol.buildResponsesRequestJson("Pizza Hut", "walking", loc)
        assertEquals("gpt-4o-mini", req.getString("model"))
        val tool = req.getJSONArray("tools").getJSONObject(0)
        assertEquals("web_search_preview", tool.getString("type"))
        assertEquals("GB", tool.getJSONObject("user_location").getString("country"))
        assertEquals("Nottingham", tool.getJSONObject("user_location").getString("city"))
        assertTrue(req.getString("input").contains("3 Edingley Square, Nottingham NG5 3DU, UK"))

        val fakeResp = """
            {
              "output": [
                {
                  "type": "message",
                  "content": [
                    { "type": "output_text", "text": "Pizza Hut Delivery, 520 Mansfield Rd, Sherwood, Nottingham NG5 2FR (~0.8 km, 10 min walk)." }
                  ]
                }
              ]
            }
        """.trimIndent()
        val extracted = WebPlaceSearchProtocol.extractOutputText(fakeResp)
        assertTrue(extracted!!.contains("520 Mansfield Rd"))
    }

    @Test
    fun `WebFactSearchProtocol builds slim search request, strips markdown links, and parses DDG fallback`() {
        val loc = UserLocationDetails(
            point = GeoPoint(52.98576, -1.15245),
            fullAddress = "3 Edingley Square, Nottingham NG5 3DU, UK",
            city = "Nottingham",
            countryCode = "GB"
        )
        val req = WebFactSearchProtocol.buildResponsesRequestJson("Nottingham weather today", loc, "2026-12-06")
        assertEquals("gpt-4o-mini", req.getString("model"))
        val tool = req.getJSONArray("tools").getJSONObject(0)
        assertEquals("web_search_preview", tool.getString("type"))
        assertEquals("low", tool.getString("search_context_size"))
        assertEquals("GB", tool.getJSONObject("user_location").getString("country"))
        assertEquals("Nottingham", tool.getJSONObject("user_location").getString("city"))
        assertTrue(req.getString("input").contains("2026-12-06"))

        val fakeResp = """
            {
              "output_text": "**Nottingham** is 8C and partly cloudy today ([BBC Weather](https://bbc.co.uk/weather)). High of 10C."
            }
        """.trimIndent()
        val slim = WebFactSearchProtocol.extractAndSlimAnswer(fakeResp)
        assertEquals("Nottingham is 8C and partly cloudy today (BBC Weather). High of 10C.", slim)

        val ddgJson = """
            {
              "AbstractText": "Nottingham is a city in Nottinghamshire, England.",
              "Answer": ""
            }
        """.trimIndent()
        assertEquals(
            "Nottingham is a city in Nottinghamshire, England.",
            WebFactSearchProtocol.parseDuckDuckGoFallback(ddgJson)
        )

        val outJson = JSONObject(WebFactSearchProtocol.formatToolOutputJson("test", slim, "openai_web_search"))
        assertEquals("openai_web_search", outJson.getString("source"))
        assertTrue(outJson.getString("answer").contains("8C"))
    }
}

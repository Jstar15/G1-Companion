package com.jstar.g1companion.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardNewsServiceTest {

    @Test
    fun parseRssExtractsCdataAndUnescapesEntities() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel>
              <title>BBC News - World</title>
              <item>
                <title><![CDATA[Global summit reaches &amp; signs &quot;historic&quot; deal]]></title>
                <description><![CDATA[<p>Leaders agreed on <b>new targets</b> today.</p>]]></description>
              </item>
              <item>
                <title>Mars rover finds &#39;unusual&#39; rock formation</title>
                <description>Scientists are analysing the samples.</description>
              </item>
            </channel></rss>
        """.trimIndent()

        val items = DashboardNewsService.parseRss(xml, "BBC WORLD")
        assertEquals(2, items.size)
        assertEquals("Global summit reaches & signs \"historic\" deal", items[0].title)
        assertEquals("Leaders agreed on new targets today.", items[0].summary)
        assertEquals("BBC WORLD", items[0].source)
        assertEquals("Mars rover finds 'unusual' rock formation", items[1].title)
    }

    @Test
    fun formatForGlassesProducesFiveLinesWithinWidthBudget() {
        val item = NewsItem(
            title = "Scientists discover a remarkable new coral reef thriving deep beneath the Pacific Ocean",
            source = "BBC WORLD",
            summary = "Researchers say the ecosystem has been untouched for centuries."
        )
        val lines = DashboardNewsService.formatForGlasses(
            item = item,
            index = 2,
            total = 15,
            clockTime = "14:32"
        )
        assertEquals(5, lines.size)
        assertTrue(lines[0].startsWith("14:32"))
        assertTrue(lines[0].endsWith("[3/15]"))
        lines.forEach { line ->
            assertTrue("Line too wide (${line.length}): '$line'", line.length <= 36)
        }
    }

    @Test
    fun wrapTextHandlesLongSingleWordAndTruncatesCleanly() {
        val lines = DashboardNewsService.wrapText(
            "Supercalifragilisticexpialidociouswordthatiswaytoolong plus more words here",
            maxChars = 20,
            maxLines = 2
        )
        assertEquals(2, lines.size)
        lines.forEach { assertTrue(it.length <= 20) }
    }

    @Test
    fun quickNoteFrameMatchesCapturedReferenceGreetingBytes() {
        val frame = DashboardQuickNoteFrame.buildSet(
            seq = 0x32,
            slot = 1,
            title = "Greeting",
            body = "Hello."
        )
        val expectedHex = "1e1c00320301000100010108" +
            "Greeting".toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) } +
            "0600" +
            "Hello.".toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }
        val actualHex = frame.joinToString("") { "%02x".format(it) }
        assertEquals(expectedHex, actualHex)
    }

    @Test
    fun quickNoteClearFrameMatchesCapturedDeleteBytes() {
        val frame = DashboardQuickNoteFrame.buildClear(seq = 0x29, slot = 3)
        val actualHex = frame.joinToString("") { "%02x".format(it) }
        assertEquals("1e100029030100010003000100010000", actualHex)
    }

    @Test
    fun parseOpenMeteoFormatsWeatherQuickNoteCleanly() {
        val json = """
            {
              "current": {
                "temperature_2m": 29.4,
                "apparent_temperature": 32.1,
                "relative_humidity_2m": 68,
                "weather_code": 2,
                "wind_speed_10m": 12.3
              },
              "daily": {
                "temperature_2m_max": [33.2],
                "temperature_2m_min": [25.1]
              }
            }
        """.trimIndent()
        val snap = DashboardWeatherService.parseOpenMeteo(json, "Bangkok")
        assertTrue(snap != null)
        assertEquals("WEATHER · 29°C · Bangkok", snap!!.quickNoteTitle())
        assertEquals("Partly cloudy · Feels 32° · H:33° L:25° · Wind 12km/h", snap.quickNoteBody())
    }

    @Test
    fun parseYahooChartFormatsStockQuoteCleanly() {
        val json = """
            {
              "chart": {
                "result": [
                  {
                    "meta": {
                      "symbol": "NVDA",
                      "currency": "USD",
                      "regularMarketPrice": 138.45,
                      "chartPreviousClose": 135.29
                    }
                  }
                ]
              }
            }
        """.trimIndent()
        val quote = DashboardStocksService.parseYahooChart(json, "NVDA")
        assertTrue(quote != null)
        assertEquals("NVDA [1/6]", quote!!.quickNoteTitle(0, 6))
        assertEquals("$138.45  +2.34% (+3.16)", quote.quickNoteBody())
    }
}

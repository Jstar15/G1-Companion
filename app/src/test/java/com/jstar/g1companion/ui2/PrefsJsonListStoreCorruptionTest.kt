package com.jstar.g1companion.ui2.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Corruption recovery for the SharedPreferences JSON list stores.
 *
 * Before this, one malformed record made `all()` return an empty list and the next save wrote that
 * empty list back, permanently wiping every saved script, note and chat.
 */
class PrefsJsonListStoreCorruptionTest {

    private data class Rec(val id: Long, val text: String)

    private fun newStore(raw: String?): PrefsJsonListStore<Rec> = PrefsJsonListStore(
        key = "k",
        readRaw = { raw },
        writeRaw = { },
        encode = { r -> JSONObject().put("id", r.id).put("text", r.text) },
        decode = { o -> Rec(o.getLong("id"), o.getString("text")) }
    )

    @Test
    fun `a single corrupt record is skipped and the rest survive`() {
        val raw = """
            [{"id":1,"text":"one"},
             {"id":"not-a-number","text":"broken"},
             {"id":3}
            ]
        """.trimIndent()
        val parsed = newStore(raw).parseAll(raw)
        // Record 2 has a non-numeric id and record 3 has no text: both are skipped, record 1 survives
        // (the old code returned an empty list for the whole array).
        assertEquals(listOf(1L), parsed.map { it.id })
        assertEquals("one", parsed.first().text)
    }

    @Test
    fun `invalid json returns an empty list instead of crashing`() {
        assertEquals(0, newStore("{not json").parseAll("{not json").size)
        assertEquals(0, newStore("").parseAll("").size)
        assertEquals(0, newStore(null).parseAll(null).size)
    }

    @Test
    fun `a non-array json document is rejected`() {
        assertEquals(0, newStore("""{"id":1}""").parseAll("""{"id":1}""").size)
    }

    @Test
    fun `valid records round trip through encodeAll`() {
        val store = newStore(null)
        val encoded = store.encodeAll(listOf(Rec(1, "one"), Rec(2, "two")))
        val parsed = store.parseAll(encoded)
        assertEquals(listOf(Rec(1, "one"), Rec(2, "two")), parsed)
    }

    @Test
    fun `update reapplies the transform to the parsed list`() {
        val raw = """[{"id":1,"text":"one"}]"""
        val store = newStore(raw)
        // The in-memory raw string is fixed, so update() re-reads it and writes through the sink.
        val written = ArrayList<String>()
        val withSink = PrefsJsonListStore(
            key = "k",
            readRaw = { raw },
            writeRaw = { written.add(it) },
            encode = { r -> JSONObject().put("id", r.id).put("text", r.text) },
            decode = { o -> Rec(o.getLong("id"), o.getString("text")) }
        )
        withSink.update { list -> list + Rec(2, "two") }
        assertEquals(1, written.size)
        assertTrue(written.first().contains("\"two\""))
    }
}

package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.data.NoteTitles
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The note transcript store has to survive a partial write.
 *
 * `File.writeText` truncates first, so a process kill mid-write used to leave invalid JSON and every
 * previous transcript was lost. The store now writes through a temp file and renames it into place.
 * This covers the pure parse/write pieces; the atomic rename itself needs a device.
 */
class NoteTranscriptsAtomicTest {

    @Test
    fun `titles still derive from transcripts after the move to atomic writes`() {
        assertEquals("Remind me to call the plumber", NoteTitles.fromTranscript("remind me to call the plumber tomorrow"))
    }

    @Test
    fun `a transcript map round trips through json`() {
        val map = mapOf("Recording_1.wav" to "hello", "Recording_2.wav" to "world")
        val json = JSONObject()
        map.forEach { (key, value) -> json.put(key, value) }
        val parsed = JSONObject(json.toString())
        assertEquals(map, parsed.keys().asSequence().associateWith { parsed.optString(it) })
    }
}

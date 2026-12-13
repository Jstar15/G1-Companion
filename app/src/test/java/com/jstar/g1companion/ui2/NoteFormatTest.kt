package com.jstar.g1companion.ui2.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

/** Pure formatting/grouping rules behind the Transcribe page. */
class NoteFormatTest {

    private val zone = ZoneId.of("Europe/London")
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int): Long =
        java.time.ZonedDateTime.of(y, m, d, h, min, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun `formats date clock and month label like the reference rows`() {
        val ts = at(2026, 12, 5, 15, 32)
        assertEquals("05/12/2026", NoteFormat.date(ts, zone))
        assertEquals("15:32", NoteFormat.clock(ts, zone))
        assertEquals("December 2026", NoteFormat.monthLabel(ts, zone))
        assertEquals("2026-12", NoteFormat.monthKey(ts, zone))
    }

    @Test
    fun `formats durations the way the reference does`() {
        assertEquals("12 sec", NoteFormat.duration(12))
        assertEquals("59 sec", NoteFormat.duration(59))
        assertEquals("1 min 00 sec", NoteFormat.duration(60))
        assertEquals("4 min 05 sec", NoteFormat.duration(245))
    }

    @Test
    fun `groups notes by month newest first and keeps order inside a group`() {
        val notes = listOf(
            TranscriptionNote(1, at(2026, 10, 2, 9, 0), 42, "oct"),
            TranscriptionNote(2, at(2026, 12, 5, 15, 32), 12, "dec-early"),
            TranscriptionNote(3, at(2026, 12, 9, 10, 0), 30, "dec-late")
        )
        val grouped = NoteFormat.groupByMonth(notes)
        assertEquals(listOf("2026-12", "2026-10"), grouped.map { it.first })
        assertEquals(listOf("dec-late", "dec-early"), grouped[0].second.map { it.text })
        assertEquals(listOf("oct"), grouped[1].second.map { it.text })
    }
}

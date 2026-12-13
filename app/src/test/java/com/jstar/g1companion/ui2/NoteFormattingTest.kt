package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.screens.G1NoteRow
import com.jstar.g1companion.ui2.screens.noteSubtitle
import com.jstar.g1companion.ui2.screens.playbackClock
import org.junit.Assert.assertEquals
import org.junit.Test

class NoteFormattingTest {

    @Test
    fun `playback clock formats minutes and seconds`() {
        assertEquals("0:00", playbackClock(0))
        assertEquals("0:05", playbackClock(5_000))
        assertEquals("1:05", playbackClock(65_000))
        assertEquals("12:34", playbackClock(754_000))
    }

    @Test
    fun `playback clock clamps negative positions`() {
        assertEquals("0:00", playbackClock(-2_000))
    }

    @Test
    fun `note subtitle omits the date when the timestamp is unknown`() {
        val row = G1NoteRow(id = 1L, name = "Quick note", duration = "00:05", timestampMillis = 0L)
        assertEquals("00:05", noteSubtitle(row))
    }

    @Test
    fun `note subtitle appends a short date when known`() {
        val millis = java.time.ZonedDateTime.of(2026, 9, 3, 21, 45, 0, 0, java.time.ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        val row = G1NoteRow(id = 1L, name = "Quick note", duration = "00:05", timestampMillis = millis)
        assertEquals("00:05 - 3 Sept 21:45", noteSubtitle(row))
    }
}

package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.screens.recordingClock
import org.junit.Assert.assertEquals
import org.junit.Test

/** Recording timer formatting for the Quick Note page. */
class QuickNoteClockTest {

    @Test
    fun `formats sub-minute and minute durations`() {
        assertEquals("0:00", recordingClock(0))
        assertEquals("0:07", recordingClock(7))
        assertEquals("1:05", recordingClock(65))
        assertEquals("12:00", recordingClock(720))
    }
}

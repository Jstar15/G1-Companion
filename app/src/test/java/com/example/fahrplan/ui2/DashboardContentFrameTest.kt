package com.example.fahrplan.ui2

import com.example.fahrplan.dashboard.DashboardContentFrame
import com.example.fahrplan.dashboard.DashboardWidget
import org.junit.Assert.assertArrayEquals
import org.junit.Test

/** Pinned to the content frame captured while the reference lens was drawing its widget panel. */
class DashboardContentFrameTest {

    @Test
    fun `news content frame matches the capture`() {
        // Captured: 06 0c 00 69 03 01 00 01 00 00 04 01
        assertArrayEquals(
            byteArrayOf(0x06, 0x0c, 0x00, 0x69, 0x03, 0x01, 0x00, 0x01, 0x00, 0x00, 0x04, 0x01),
            DashboardContentFrame.build(0x69, DashboardWidget.NEWS)
        )
    }

    @Test
    fun `each widget puts its slot in the content frame`() {
        DashboardWidget.entries.forEach { widget ->
            val frame = DashboardContentFrame.build(1, widget)
            org.junit.Assert.assertEquals(widget.wireIndex.toByte(), frame[10])
        }
    }
}

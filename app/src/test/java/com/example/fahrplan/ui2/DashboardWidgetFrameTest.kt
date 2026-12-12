package com.example.fahrplan.ui2

import com.example.fahrplan.dashboard.DashboardWidget
import com.example.fahrplan.dashboard.DashboardWidgetFrame
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class DashboardWidgetFrameTest {

    private fun hex(bytes: ByteArray): String = bytes.joinToString(" ") { "%02x".format(it) }

    @Test
    fun `frame matches the captured reference greeting`() {
        // Captured from the shipped app: 1e 1c 00 32 03 01 00 01 00 01 01 08 "Greeting" 06 00 "Hello."
        val built = DashboardWidgetFrame.build(
            seq = 0x32,
            widget = DashboardWidget.QUICK_NOTE,
            key = "Greeting",
            value = "Hello."
        )
        assertArrayEquals(
            byteArrayOf(
                0x1e, 0x1c, 0x00, 0x32, 0x03, 0x01, 0x00, 0x01, 0x00, 0x01, 0x01,
                0x08, 0x47, 0x72, 0x65, 0x65, 0x74, 0x69, 0x6e, 0x67,
                0x06, 0x00, 0x48, 0x65, 0x6c, 0x6c, 0x6f, 0x2e
            ),
            built
        )
    }

    @Test
    fun `length byte covers the whole frame`() {
        val built = DashboardWidgetFrame.build(1, DashboardWidget.NEWS, "Greeting", "Hi")
        org.junit.Assert.assertEquals(built.size.toByte(), built[1])
    }

    @Test
    fun `widget indices follow the reference order`() {
        org.junit.Assert.assertEquals(1, DashboardWidgetFrame.widgetIndex(DashboardWidget.QUICK_NOTE))
        org.junit.Assert.assertEquals(3, DashboardWidgetFrame.widgetIndex(DashboardWidget.NEWS))
        org.junit.Assert.assertEquals(4, DashboardWidgetFrame.widgetIndex(DashboardWidget.MAP))
    }
}

package com.example.fahrplan.ui2

import com.example.fahrplan.dashboard.DashboardDisplayMode
import com.example.fahrplan.dashboard.DashboardLayoutFrame
import org.junit.Assert.assertArrayEquals
import org.junit.Test

/**
 * Pinned against frames captured from the shipped app while it switched modes (2026-12-12):
 *
 * ```
 * Full    : 06 0c 00 1f 03 01 00 01 00 00 00 01
 * Dual    : 06 0c 00 16 04 01 00 01 00 01 01 01
 * Minimal : 06 0c 00 1b 05 01 00 01 00 01 02 01
 * ```
 */
class DashboardLayoutFrameTest {

    private fun frame(mode: DashboardDisplayMode, seq: Int = 0x16) = DashboardLayoutFrame.build(seq, mode)

    @Test
    fun `full matches the captured frame`() {
        assertArrayEquals(
            byteArrayOf(0x06, 0x0c, 0x00, 0x16, 0x03, 0x01, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01),
            frame(DashboardDisplayMode.FULL)
        )
    }

    @Test
    fun `dual matches the captured frame`() {
        assertArrayEquals(
            byteArrayOf(0x06, 0x0c, 0x00, 0x16, 0x04, 0x01, 0x00, 0x01, 0x00, 0x01, 0x01, 0x01),
            frame(DashboardDisplayMode.DUAL)
        )
    }

    @Test
    fun `minimal matches the captured frame`() {
        assertArrayEquals(
            byteArrayOf(0x06, 0x0c, 0x00, 0x16, 0x05, 0x01, 0x00, 0x01, 0x00, 0x01, 0x02, 0x01),
            frame(DashboardDisplayMode.MINIMAL)
        )
    }

    @Test
    fun `nudge matches the reference display packet`() {
        assertArrayEquals(
            byteArrayOf(0x22, 0x05, 0x00, 0x17, 0x01),
            DashboardLayoutFrame.nudge(0x17)
        )
    }
}

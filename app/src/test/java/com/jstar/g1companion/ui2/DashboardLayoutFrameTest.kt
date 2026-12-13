package com.jstar.g1companion.ui2

import com.jstar.g1companion.dashboard.DashboardDisplayMode
import com.jstar.g1companion.dashboard.DashboardLayoutFrame
import org.junit.Assert.assertArrayEquals
import org.junit.Test

/**
 * Frames captured from the shipped app while switching modes and widgets one tap at a time
 * (2026-12-12):
 *
 * ```
 * Full    : 06 07 00 1c 06 00 02
 * Dual    : 06 07 00 22 06 01 02
 * Minimal : 06 07 00 27 06 02 02
 * Widget  : 06 07 00 31 06 00 00 (calendar) / … 06 00 01 (quick note) / … 06 00 04 (news)
 * ```
 */
class DashboardLayoutFrameTest {

    @Test
    fun `full matches the captured frame`() {
        assertArrayEquals(
            byteArrayOf(0x06, 0x07, 0x00, 0x1c, 0x06, 0x00, 0x02),
            DashboardLayoutFrame.build(0x1c, DashboardDisplayMode.FULL)
        )
    }

    @Test
    fun `dual matches the captured frame`() {
        assertArrayEquals(
            byteArrayOf(0x06, 0x07, 0x00, 0x22, 0x06, 0x01, 0x02),
            DashboardLayoutFrame.build(0x22, DashboardDisplayMode.DUAL)
        )
    }

    @Test
    fun `minimal matches the captured frame`() {
        assertArrayEquals(
            byteArrayOf(0x06, 0x07, 0x00, 0x27, 0x06, 0x02, 0x02),
            DashboardLayoutFrame.build(0x27, DashboardDisplayMode.MINIMAL)
        )
    }

}

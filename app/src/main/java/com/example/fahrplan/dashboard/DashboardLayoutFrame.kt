package com.example.fahrplan.dashboard

/**
 * Lens dashboard layout frame. Decoded from the reference app's live traffic (2026-12-12):
 *
 * ```
 * Full    : 06 0c 00 <seq> 03 01 00 01 00 00 00 01
 * Dual    : 06 0c 00 <seq> 04 01 00 01 00 01 01 01
 * Minimal : 06 0c 00 <seq> 05 01 00 01 00 01 02 01
 * ```
 *
 * The subtype byte at index 4 is `0x03 + mode` and the mode itself sits at index 10, so the earlier
 * "single byte at the end" guess only ever produced the Full frame.
 */
object DashboardLayoutFrame {

    fun build(seq: Int, mode: DashboardDisplayMode): ByteArray {
        val subtype = (0x03 + mode.ordinal).toByte()
        val flagA = if (mode == DashboardDisplayMode.FULL) 0x00 else 0x01
        return byteArrayOf(
            0x06,
            0x0C,
            0x00,
            (seq and 0xFF).toByte(),
            subtype,
            0x01,
            0x00,
            0x01,
            0x00,
            flagA.toByte(),
            mode.ordinal.toByte(),
            0x01
        )
    }

    /** `22 05 00 <seq> 01`: the display nudge the reference sends right after a layout change. */
    fun nudge(seq: Int): ByteArray = byteArrayOf(
        0x22,
        0x05,
        0x00,
        (seq and 0xFF).toByte(),
        0x01
    )
}

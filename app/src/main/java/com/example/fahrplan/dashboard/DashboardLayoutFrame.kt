package com.example.fahrplan.dashboard

/**
 * Lens dashboard layout frame. The reference app emits this when the display mode changes:
 *
 * `06 0c 00 <seq> 03 01 00 01 00 00 00 <mode>`
 *
 * Captured sample: `06 0c 00 2e 03 01 00 01 00 00 00 01` immediately after switching the mode.
 * The trailing byte is the layout selector; the mapping is probed on-device.
 */
object DashboardLayoutFrame {

    fun build(seq: Int, modeByte: Int): ByteArray = byteArrayOf(
        0x06,
        0x0C,
        0x00,
        (seq and 0xFF).toByte(),
        0x03,
        0x01,
        0x00,
        0x01,
        0x00,
        0x00,
        0x00,
        (modeByte and 0xFF).toByte()
    )
}

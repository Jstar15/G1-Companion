package com.jstar.g1companion.dashboard

/**
 * Dashboard content frame captured from the reference app while its lens was drawing the panel:
 *
 * `06 0c 00 <seq> 03 01 00 01 00 00 <slot> 01`
 *
 * Widget content is out of scope, but the lens still needs this frame to leave its "Loading" state
 * once Full/Dual is selected. Slot 0 resolves it to the status/calendar panel, which then reports a
 * stable empty state instead of waiting forever.
 */
object DashboardContentFrame {

    const val SLOT_CALENDAR = 0

    fun build(seq: Int, slot: Int = SLOT_CALENDAR): ByteArray = byteArrayOf(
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
        (slot and 0xFF).toByte(),
        0x01
    )
}


package com.example.fahrplan.dashboard

/**
 * Lens dashboard mode + widget frame. Decoded by driving the shipped app one tap at a time and
 * capturing its traffic (2026-12-12):
 *
 * ```
 * Full    : 06 07 00 <seq> 06 00 02
 * Dual    : 06 07 00 <seq> 06 01 02
 * Minimal : 06 07 00 <seq> 06 02 02
 * ```
 *
 * Widget selection reuses the same frame with the first field zeroed:
 *
 * ```
 * Calendar  : 06 07 00 <seq> 06 00 00
 * QuickNote : 06 07 00 <seq> 06 00 01
 * News      : 06 07 00 <seq> 06 00 04
 * ```
 *
 * The earlier `06 0c` family turned out to be combine-card updates, not the mode switch.
 */
object DashboardLayoutFrame {

    fun build(seq: Int, mode: DashboardDisplayMode): ByteArray = byteArrayOf(
        0x06,
        0x07,
        0x00,
        (seq and 0xFF).toByte(),
        0x06,
        mode.ordinal.toByte(),
        0x02
    )

    /** Widget selection frame, using the reference's widget indices. */
    fun widget(seq: Int, widget: DashboardWidget): ByteArray = byteArrayOf(
        0x06,
        0x07,
        0x00,
        (seq and 0xFF).toByte(),
        0x06,
        0x00,
        widget.wireIndex.toByte()
    )

    /** `22 05 00 <seq> 01`: display nudge used around some dashboard updates. */
    fun nudge(seq: Int): ByteArray = byteArrayOf(
        0x22,
        0x05,
        0x00,
        (seq and 0xFF).toByte(),
        0x01
    )
}

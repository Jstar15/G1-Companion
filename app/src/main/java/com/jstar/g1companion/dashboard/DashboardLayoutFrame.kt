package com.jstar.g1companion.dashboard

/**
 * Lens dashboard layout frame. Decoded from the reference app's live traffic (2026-12-12):
 *
 * ```
 * Full    : 06 07 00 <seq> 06 00 02
 * Dual    : 06 07 00 <seq> 06 01 02
 * Minimal : 06 07 00 <seq> 06 02 02
 * ```
 *
 * Widget content is out of scope: the panel is painted by a proprietary `06 bd` raster we could not
 * recover, so the app only configures the layout.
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

    /** `22 05 00 <seq> 01`: display nudge the lens expects around dashboard updates. */
    fun nudge(seq: Int): ByteArray = byteArrayOf(
        0x22,
        0x05,
        0x00,
        (seq and 0xFF).toByte(),
        0x01
    )
}

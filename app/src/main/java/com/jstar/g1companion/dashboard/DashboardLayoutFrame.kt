package com.jstar.g1companion.dashboard

/**
 * Lens dashboard layout frame. Decoded from the reference app's live traffic (2026-12-12):
 *
 * ```
 * Full    : 06 07 00 <seq> 06 00 02
 * Minimal : 06 07 00 <seq> 06 02 02
 * ```
 *
 * Uses [DashboardDisplayMode.wireCode] (not `ordinal`) so Minimal stays `0x02` on the wire.
 */
object DashboardLayoutFrame {

    fun build(seq: Int, mode: DashboardDisplayMode): ByteArray = byteArrayOf(
        0x06,
        0x07,
        0x00,
        (seq and 0xFF).toByte(),
        0x06,
        mode.wireCode,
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

package com.example.fahrplan.dashboard

/**
 * Dashboard content frame captured while the reference app's lens was drawing the widget panel
 * (2026-12-12, real look-up):
 *
 * ```
 * 06 0c 00 <seq> 03 01 00 01 00 00 <slot> 01
 * ```
 *
 * The trailing slot matches the selected widget (note 1, map 3, news 4) and the whole burst is:
 * `06 07 …` (mode+slot) -> `06 16 …` (time) -> `06 0c …` (content) -> `22 05 … 01` (display nudge).
 */
object DashboardContentFrame {

    fun build(seq: Int, widget: DashboardWidget): ByteArray = byteArrayOf(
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
        widget.wireIndex.toByte(),
        0x01
    )
}

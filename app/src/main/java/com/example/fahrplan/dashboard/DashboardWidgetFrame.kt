package com.example.fahrplan.dashboard

/**
 * Lens dashboard widget text frame, decoded from the reference app's BLE traffic:
 *
 * `1e <len> 00 <seq> 03 01 00 01 00 <widget> 01 <keyLen> <key> <valueLenLo> <valueLenHi> <value>`
 *
 * The captured example `1e 1c 00 32 03 01 00 01 00 01 01 08 "Greeting" 06 00 "Hello."` matches this
 * layout exactly (widget 1 = QuickNote in the reference's widget order).
 */
object DashboardWidgetFrame {

    /** Widget indices follow the reference order: QuickNote, Stocks, News, Map (Stocks unused here). */
    fun widgetIndex(widget: DashboardWidget): Int = when (widget) {
        DashboardWidget.QUICK_NOTE -> 1
        DashboardWidget.NEWS -> 3
        DashboardWidget.MAP -> 4
    }

    fun build(seq: Int, widget: DashboardWidget, key: String, value: String): ByteArray {
        val keyBytes = key.toByteArray(Charsets.UTF_8)
        val valueBytes = value.toByteArray(Charsets.UTF_8)
        val header = byteArrayOf(
            0x1E,
            0x00, // length, patched below
            0x00,
            (seq and 0xFF).toByte(),
            0x03,
            0x01,
            0x00,
            0x01,
            0x00,
            widgetIndex(widget).toByte(),
            0x01
        )
        val total = header.size + 1 + keyBytes.size + 2 + valueBytes.size
        val out = ByteArray(total)
        header.copyInto(out)
        out[1] = total.toByte()
        var index = header.size
        out[index++] = keyBytes.size.toByte()
        keyBytes.copyInto(out, index)
        index += keyBytes.size
        out[index++] = (valueBytes.size and 0xFF).toByte()
        out[index++] = ((valueBytes.size shr 8) and 0xFF).toByte()
        valueBytes.copyInto(out, index)
        return out
    }
}

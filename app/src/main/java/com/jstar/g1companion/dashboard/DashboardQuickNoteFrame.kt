package com.jstar.g1companion.dashboard

/**
 * Even G1 Dashboard Quick Note (`0x1E`) frame encoder.
 *
 * Writes directly into the firmware's native right-hand Dashboard Quick Note panel (the panel
 * that defaults to "Greeting / No quick note yet").
 *
 * Verified byte-for-byte against live FW 1.6.6 captures:
 * - Set note:
 *   `1E <lenLo> <lenHi> <seq> 03 01 00 01 00 <slot> 01 <titleLen> <title> <bodyLenLo> <bodyLenHi> <body>`
 *   e.g. `1e 1c 00 32 03 01 00 01 00 01 01 08 "Greeting" 06 00 "Hello."`
 * - Clear note:
 *   `1E 10 00 <seq> 03 01 00 01 00 <slot> 00 01 00 01 00 00`
 */
object DashboardQuickNoteFrame {

    const val DEFAULT_SLOT = 1
    private const val MAX_TITLE_BYTES = 36
    private const val MAX_BODY_BYTES = 130

    fun buildSet(
        seq: Int,
        slot: Int = DEFAULT_SLOT,
        title: String,
        body: String
    ): ByteArray {
        val titleBytes = truncateUtf8(title.trim(), MAX_TITLE_BYTES)
        val bodyBytes = truncateUtf8(body.trim(), MAX_BODY_BYTES)
        val header = byteArrayOf(
            0x1E,
            0x00, // lenLo
            0x00, // lenHi
            (seq and 0xFF).toByte(),
            0x03,
            0x01,
            0x00,
            0x01,
            0x00,
            (slot and 0xFF).toByte(),
            0x01 // action = set/update
        )
        val total = header.size + 1 + titleBytes.size + 2 + bodyBytes.size
        val out = ByteArray(total)
        header.copyInto(out)
        out[1] = (total and 0xFF).toByte()
        out[2] = ((total shr 8) and 0xFF).toByte()
        var idx = header.size
        out[idx++] = (titleBytes.size and 0xFF).toByte()
        titleBytes.copyInto(out, idx)
        idx += titleBytes.size
        out[idx++] = (bodyBytes.size and 0xFF).toByte()
        out[idx++] = ((bodyBytes.size shr 8) and 0xFF).toByte()
        bodyBytes.copyInto(out, idx)
        return out
    }

    fun buildClear(seq: Int, slot: Int = DEFAULT_SLOT): ByteArray = byteArrayOf(
        0x1E,
        0x10,
        0x00,
        (seq and 0xFF).toByte(),
        0x03,
        0x01,
        0x00,
        0x01,
        0x00,
        (slot and 0xFF).toByte(),
        0x00, // action = clear/delete
        0x01,
        0x00,
        0x01,
        0x00,
        0x00
    )

    private fun truncateUtf8(text: String, maxBytes: Int): ByteArray {
        val raw = text.toByteArray(Charsets.UTF_8)
        if (raw.size <= maxBytes) return raw
        val sb = StringBuilder()
        var bytes = 0
        for (ch in text) {
            val chLen = ch.toString().toByteArray(Charsets.UTF_8).size
            if (bytes + chLen > maxBytes) break
            sb.append(ch)
            bytes += chLen
        }
        return sb.toString().trimEnd().toByteArray(Charsets.UTF_8)
    }
}

package com.jstar.g1companion.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Frame layout checks against traffic captured from the original app (logcat `ble_R: sent ...`).
 */
class TeleprompterPacketTest {

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString(" ") { "%02x".format(it) }

    @Test
    fun `page packet matches the captured init frame`() {
        val packet = TeleprompterPagePacket(
            seq = 0x39,
            page = 1,
            lines = 1,
            flags = 0x8000,
            text = "\nWelcome to G1.\n"
        )
        assertEquals(
            "09 1c 00 39 01 02 00 01 00 01 80 00 0a 57 65 6c 63 6f 6d 65 20 74 6f 20 47 31 2e 0a",
            hex(packet.bytes)
        )
    }

    @Test
    fun `window packet matches the captured scroll frame`() {
        val packet = TeleprompterWindowPacket(
            seq = 0x02,
            page = 1,
            lines = 7,
            text = "Welcome to G1."
        )
        assertEquals(
            "09 1a 00 02 07 02 00 01 00 07 00 00 57 65 6c 63 6f 6d 65 20 74 6f 20 47 31 2e",
            hex(packet.bytes)
        )
    }

    @Test
    fun `tick packet matches the captured progress frame`() {
        assertArrayEquals(
            byteArrayOf(0x25, 0x06, 0x00, 0x32, 0x04, 0x32),
            TeleprompterTickPacket(seq = 0x32).bytes
        )
    }

    @Test
    fun `frame length byte counts the whole frame`() {
        val packet = TeleprompterPagePacket(seq = 1, page = 1, lines = 1, flags = 0x8000, text = "abc")
        assertEquals(packet.bytes.size.toByte(), packet.bytes[1])
    }
}

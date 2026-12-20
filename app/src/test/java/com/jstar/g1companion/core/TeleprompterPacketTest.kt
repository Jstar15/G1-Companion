package com.jstar.g1companion.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Byte-for-byte frame layout verification against live `com.even.g1` captures on FW `1.6.6`
 * (`ble_L` / `ble_R` logcat, 2026-12-20).
 */
class TeleprompterPacketTest {

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString(" ") { "%02x".format(it) }

    @Test
    fun `auto init chunk matches captured FW 1_6_6 frame`() {
        val packet = TeleprompterInitChunkPacket(
            seq = 0x0e,
            totalChunks = 2,
            chunkIndex = 1,
            mode = TeleprompterModeWire.AUTO,
            progressPercent = 0,
            text = "\nWelcome to G1.\n"
        )
        assertEquals(
            "09 1c 00 0e 01 02 00 01 00 01 80 00 0a 57 65 6c 63 6f 6d 65 20 74 6f 20 47 31 2e 0a",
            hex(packet.bytes)
        )
    }

    @Test
    fun `manual and ai mode flags match captured bytes`() {
        val manual = TeleprompterInitChunkPacket(
            seq = 0x09,
            totalChunks = 2,
            chunkIndex = 1,
            mode = TeleprompterModeWire.MANUAL,
            progressPercent = 0,
            text = "hi"
        )
        val ai = TeleprompterInitChunkPacket(
            seq = 0x05,
            totalChunks = 2,
            chunkIndex = 1,
            mode = TeleprompterModeWire.AI,
            progressPercent = 0x1d,
            text = "hi"
        )
        assertEquals(0x81.toByte(), manual.bytes[10])
        assertEquals(0x00.toByte(), manual.bytes[11])
        assertEquals(0x82.toByte(), ai.bytes[10])
        assertEquals(0x1d.toByte(), ai.bytes[11])
    }

    @Test
    fun `auto update uses subcmd 0x07 and manual update uses subcmd 0x03`() {
        val autoUpdate = TeleprompterUpdateChunkPacket(
            seq = 0x05,
            manual = false,
            totalChunks = 2,
            chunkIndex = 1,
            progressPercent = 7,
            text = "Welcome to G1.\n\n"
        )
        assertEquals(
            "09 1c 00 05 07 02 00 01 00 07 00 00 57 65 6c 63 6f 6d 65 20 74 6f 20 47 31 2e 0a 0a",
            hex(autoUpdate.bytes)
        )

        val manualUpdate = TeleprompterUpdateChunkPacket(
            seq = 0x01,
            manual = true,
            totalChunks = 2,
            chunkIndex = 1,
            progressPercent = 0x15,
            text = "   hi"
        )
        assertEquals(0x03.toByte(), manualUpdate.bytes[4])
        assertEquals(0x15.toByte(), manualUpdate.bytes[9])
        assertEquals(0x00.toByte(), manualUpdate.bytes[10])
        assertEquals(0x00.toByte(), manualUpdate.bytes[11])
    }

    @Test
    fun `pause and resume packets match captured 0x24 frames byte for byte`() {
        assertEquals(
            "24 12 00 01 06 01 00 00 00 00 00 00 00 00 03 00 00 00",
            hex(TeleprompterPausePacket(seq = 0x01, paused = true).bytes)
        )
        assertEquals(
            "24 12 00 04 06 00 00 00 00 00 00 00 00 00 04 00 00 00",
            hex(TeleprompterPausePacket(seq = 0x04, paused = false).bytes)
        )
    }

    @Test
    fun `native exit packet matches captured 6-byte 0x09 0x05 frame`() {
        assertEquals(
            "09 06 00 08 05 01",
            hex(TeleprompterNativeExitPacket(seq = 0x08).bytes)
        )
    }

    @Test
    fun `tick packet matches captured 0x25 heartbeat frame`() {
        assertArrayEquals(
            byteArrayOf(0x25, 0x06, 0x00, 0x32, 0x04, 0x32),
            TeleprompterTickPacket(seq = 0x32).bytes
        )
    }

    @Test
    fun `incoming ACKs route 0x09 subcommands, 0x24 pause, and 0x25 tick`() {
        val initAck = IncomingPacketType.TELEPROMPTER_RESPONSE.factory(
            byteArrayOf(0x09, 0x1d, 0x00, 0x0e, 0x01, 0x02, 0x00, 0x01, 0x00, 0x00)
        )
        val manualAck = IncomingPacketType.TELEPROMPTER_RESPONSE.factory(
            byteArrayOf(0x09, 0x3b, 0x00, 0x02, 0x03, 0x02, 0x00, 0x02, 0x00, 0x00)
        )
        val autoAck = IncomingPacketType.TELEPROMPTER_RESPONSE.factory(
            byteArrayOf(0x09, 0x4e, 0x00, 0x05, 0x07, 0x02, 0x00, 0x01, 0x00, 0x00)
        )
        val exitAck = IncomingPacketType.TELEPROMPTER_RESPONSE.factory(
            byteArrayOf(0x09, 0x06, 0x00, 0x08, 0x05, 0x01)
        )
        val pauseAck = IncomingPacketType.TELEPROMPTER_PAUSE_RESPONSE.factory(
            byteArrayOf(0x24, 0x12, 0x00, 0x01, 0x06, 0x01)
        )
        val tickAck = IncomingPacketType.TELEPROMPTER_TICK_RESPONSE.factory(
            byteArrayOf(0x25, 0x06, 0x00, 0x00, 0x04, 0x00)
        )
        assertEquals(OutgoingPacketType.TELEPROMPTER_PAGE, initAck?.responseTo)
        assertEquals(OutgoingPacketType.TELEPROMPTER_MANUAL_UPDATE, manualAck?.responseTo)
        assertEquals(OutgoingPacketType.TELEPROMPTER_WINDOW, autoAck?.responseTo)
        assertEquals(OutgoingPacketType.TELEPROMPTER_EXIT, exitAck?.responseTo)
        assertEquals(OutgoingPacketType.TELEPROMPTER_PAUSE, pauseAck?.responseTo)
        assertEquals(OutgoingPacketType.TELEPROMPTER_TICK, tickAck?.responseTo)
    }

    @Test
    fun `chunker splits multi-line window into bounded UTF-8 chunks`() {
        val text = (1..7).joinToString("\n") { "Line $it with enough words to exceed 110 bytes easily." }
        val chunks = TeleprompterChunker.splitWindow(text, maxChunkBytes = 110)
        assertTrue(chunks.size >= 2)
        chunks.forEach { chunk ->
            assertTrue(chunk.toByteArray(Charsets.UTF_8).size <= 110)
        }
        assertEquals(text, chunks.joinToString(""))
    }
}

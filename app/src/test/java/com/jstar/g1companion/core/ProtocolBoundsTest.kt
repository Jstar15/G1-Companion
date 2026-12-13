package com.jstar.g1companion.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bounds and signedness of the packets built straight from BLE notification bytes.
 *
 * Every case here threw or produced a wrong value before the hardening pass: the payloads come from
 * hardware, so a short or high-bit byte must never crash the notification callback.
 */
class ProtocolBoundsTest {

    @Test
    fun `battery level is an unsigned byte`() {
        assertEquals(80, BatteryLevelResponsePacket(byteArrayOf(0x2C, 0x66, 0x50)).level)
        assertEquals(200, BatteryLevelResponsePacket(byteArrayOf(0x2C, 0x66, 0xC8.toByte())).level)
        assertEquals(0, BatteryLevelResponsePacket(byteArrayOf(0x2C, 0x66)).level)
    }

    @Test
    fun `mic data tolerates a truncated notification`() {
        assertEquals(0, MicDataPacket(byteArrayOf()).data.size)
        assertEquals(0, MicDataPacket(byteArrayOf(0x0E)).data.size)
        assertEquals(0, MicDataPacket(byteArrayOf(0x0E, 0x01)).data.size)
        assertEquals(2, MicDataPacket(byteArrayOf(0x0E, 0x01, 0x7F, 0x7E)).data.size)
    }

    @Test
    fun `device event battery payloads are unsigned`() {
        val glasses = DeviceEventPacket(byteArrayOf(0x21, 0x0A, 0xC8.toByte())).toEvent()
        assertEquals(G1Event.GlassesSideBatteryLevel(200), glasses)

        val case = DeviceEventPacket(byteArrayOf(0x21, 0x0F, 0xE6.toByte())).toEvent()
        assertEquals(G1Event.CaseBatteryLevel(230), case)
    }

    @Test
    fun `silent mode packet reports on and off`() {
        assertTrue(SilentModeResponsePacket(byteArrayOf(0x2B, 0x69, 0x0C)).isEnabled)
        assertFalse(SilentModeResponsePacket(byteArrayOf(0x2B, 0x69, 0x0A)).isEnabled)
        assertFalse(SilentModeResponsePacket(byteArrayOf(0x2B)).isEnabled)
    }

    @Test
    fun `teleprompter frame carries a 16-bit little-endian length`() {
        val short = TeleprompterWindowPacket(seq = 1, page = 0, lines = 7, text = "short")
        val shortBytes = short.bytes
        assertEquals(0x09, shortBytes[0].toInt() and 0xFF)
        assertEquals(shortBytes.size, (shortBytes[1].toInt() and 0xFF) or ((shortBytes[2].toInt() and 0xFF) shl 8))

        val longText = "ก".repeat(300) // 600 UTF-8 bytes
        val longBytes = TeleprompterWindowPacket(seq = 1, page = 0, lines = 7, text = longText).bytes
        assertTrue(longBytes.size > 255)
        assertEquals(
            longBytes.size,
            (longBytes[1].toInt() and 0xFF) or ((longBytes[2].toInt() and 0xFF) shl 8)
        )
    }

    @Test
    fun `navigate turn info clamps the distance into two bytes`() {
        val packet = NavigateTurnInfoPacket(
            seq = 0,
            turnIcon = G1TurnIcon.STRAIGHT,
            distanceValue = 0,
            distanceUnit = G1DistanceUnit.METERS,
            etaText = "5 min",
            remainingText = "2 km",
            streetName = "Sukhumvit"
        )
        // 0x0A <len u16> <seq> 01 <icon> <dist u16> …
        assertEquals(0x0A, packet.bytes[0].toInt() and 0xFF)
        val clamped = (packet.bytes[6].toInt() and 0xFF) or ((packet.bytes[7].toInt() and 0xFF) shl 8)
        assertEquals(1, clamped)
    }
}

package com.jstar.g1companion.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigateProtocolTest {

    @Test
    fun startPacketEncodesExpectedBytes() {
        val pkt = NavigateStartPacket(seq = 5)
        assertEquals(OutgoingPacketType.NAV_CTRL, pkt.type)
        assertArrayEquals(
            byteArrayOf(0x0A, 0x06, 0x00, 0x05, 0x00, 0x01),
            pkt.bytes
        )
    }

    @Test
    fun turnInfoPacketEncodesLengthIconDistanceUnitAndNullDelimitedStrings() {
        val pkt = NavigateTurnInfoPacket(
            seq = 2,
            turnIcon = G1TurnIcon.TURN_RIGHT,
            distanceValue = 350,
            distanceUnit = G1DistanceUnit.METERS,
            etaText = "12 min",
            remainingText = "1.4 km",
            streetName = "Perry Road"
        )
        assertEquals(OutgoingPacketType.NAV_TURN, pkt.type)

        val expectedStrings = "12 min\u00001.4 km\u0000Perry Road\u0000350m\u0000\u0000".toByteArray(Charsets.UTF_8)
        val expectedLen = 10 + expectedStrings.size

        assertEquals(expectedLen, pkt.bytes.size)
        assertEquals(0x0A.toByte(), pkt.bytes[0])
        assertEquals((expectedLen and 0xFF).toByte(), pkt.bytes[1])
        assertEquals(((expectedLen ushr 8) and 0xFF).toByte(), pkt.bytes[2])
        assertEquals(0x02.toByte(), pkt.bytes[3])
        assertEquals(0x01.toByte(), pkt.bytes[4]) // sub=0x01
        assertEquals(0x03.toByte(), pkt.bytes[5]) // TURN_RIGHT
        // 350 = 0x015E little-endian -> 0x5E, 0x01
        assertEquals(0x5E.toByte(), pkt.bytes[6])
        assertEquals(0x01.toByte(), pkt.bytes[7])
        // bytes 8-9 = 0x0A, 0x00 matching official FW 1.6.6 capture
        assertEquals(0x0A.toByte(), pkt.bytes[8])
        assertEquals(0x00.toByte(), pkt.bytes[9])
        assertArrayEquals(expectedStrings, pkt.bytes.copyOfRange(10, pkt.bytes.size))
    }

    @Test
    fun miniMapChunkPacketEncodesHeaderAndPayload() {
        val slice = byteArrayOf(0x11, 0x22, 0x33, 0x44)
        val pkt = NavigateMiniMapChunkPacket(seq = 7, totalChunks = 11, chunkIndex = 3, data = slice)
        assertEquals(OutgoingPacketType.NAV_MAP, pkt.type)
        assertArrayEquals(
            byteArrayOf(0x0A, 0x0D, 0x00, 0x07, 0x02, 0x0B, 0x00, 0x03, 0x00, 0x11, 0x22, 0x33, 0x44),
            pkt.bytes
        )
    }

    @Test
    fun heartbeatAndExitPacketsEncodeExpectedBytes() {
        val hb = NavigateHeartbeatPacket(seq = 9, hbSeq = 4)
        assertEquals(OutgoingPacketType.NAV_HEARTBEAT, hb.type)
        assertArrayEquals(byteArrayOf(0x0A, 0x06, 0x00, 0x09, 0x04, 0x04), hb.bytes)

        val exit = NavigateExitPacket(seq = 10)
        assertEquals(OutgoingPacketType.NAV_CTRL, exit.type)
        assertArrayEquals(byteArrayOf(0x0A, 0x06, 0x00, 0x0A, 0x05, 0x01), exit.bytes)
    }

    @Test
    fun incomingNavAckRoutesToMatchingOutgoingType() {
        val turnAck = IncomingPacketType.NAV_RESPONSE.factory(byteArrayOf(0x0A, 0x06, 0x00, 0x02, 0x01, 0xC9.toByte()))
        assertTrue(turnAck is ProtocolAckPacket)
        assertEquals(OutgoingPacketType.NAV_TURN, turnAck?.responseTo)

        val hbAck = IncomingPacketType.NAV_RESPONSE.factory(byteArrayOf(0x0A, 0x06, 0x00, 0x09, 0x04, 0x04))
        assertTrue(hbAck is ProtocolAckPacket)
        assertEquals(OutgoingPacketType.NAV_HEARTBEAT, hbAck?.responseTo)
    }
}

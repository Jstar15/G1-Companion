package com.jstar.g1companion.ui2

import com.jstar.g1companion.core.G1DiscoveredStem
import com.jstar.g1companion.ui2.screens.G1ScanFormat
import org.junit.Assert.assertEquals
import org.junit.Test

/** Scan-sheet formatting and ordering. */
class ScanFormatTest {

    private fun stem(address: String, rssi: Int, side: String = "L", pairId: String = "3C") =
        G1DiscoveredStem(address = address, name = "G1_${pairId}_$side", pairId = pairId, side = side, rssi = rssi)

    @Test
    fun `signal buckets follow rssi thresholds`() {
        assertEquals("Strong", G1ScanFormat.signalLabel(-50))
        assertEquals("Good", G1ScanFormat.signalLabel(-70))
        assertEquals("Weak", G1ScanFormat.signalLabel(-90))
    }

    @Test
    fun `stem titles name the side and pair`() {
        assertEquals("L stem - 3C", G1ScanFormat.stemTitle(stem("AA", -50, side = "L")))
        assertEquals("R stem - 3C", G1ScanFormat.stemTitle(stem("BB", -50, side = "R")))
    }

    @Test
    fun `blank side falls back to a placeholder`() {
        assertEquals("? stem - 3C", G1ScanFormat.stemTitle(stem("AA", -50, side = "")))
    }

    @Test
    fun `sorting is strongest first and stable on ties`() {
        val a = stem("AA:01", -70)
        val b = stem("BB:02", -50)
        val c = stem("CC:03", -50)
        assertEquals(listOf("BB:02", "CC:03", "AA:01"), G1ScanFormat.sorted(listOf(a, b, c)).map { it.address })
    }
}

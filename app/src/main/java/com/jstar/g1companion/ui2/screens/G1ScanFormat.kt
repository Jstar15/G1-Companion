package com.jstar.g1companion.ui2.screens

import com.jstar.g1companion.core.G1DiscoveredStem

/** Pure formatting for the scan sheet rows. */
object G1ScanFormat {

    /** Coarse signal bucket from RSSI, matching the three-level wording the sheet uses. */
    fun signalLabel(rssi: Int): String = when {
        rssi >= -60 -> "Strong"
        rssi >= -75 -> "Good"
        else -> "Weak"
    }

    /** `L stem - 3C` style label; unknown side falls back to the raw name. */
    fun stemTitle(stem: G1DiscoveredStem): String {
        val side = stem.side.ifBlank { "?" }
        val id = stem.pairId.ifBlank { stem.name }
        return "$side stem - $id"
    }

    /** Sorted by signal strength, strongest first; addresses break ties so the order is stable. */
    fun sorted(stems: List<G1DiscoveredStem>): List<G1DiscoveredStem> =
        stems.sortedWith(compareByDescending<G1DiscoveredStem> { it.rssi }.thenBy { it.address })
}

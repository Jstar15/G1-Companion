package com.jstar.g1companion.core

/** One G1 stem discovered by a BLE scan (either side of a pair). */
data class G1DiscoveredStem(
    val address: String,
    val name: String,
    val pairId: String,
    val side: String,
    val rssi: Int
)

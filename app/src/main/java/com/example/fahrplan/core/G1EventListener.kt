package com.example.fahrplan.core

import kotlinx.coroutines.flow.Flow

sealed class G1Event {
    data object TouchpadDoubleTap : G1Event()
    data object TouchpadSingleTap : G1Event()
    data object HeadUp : G1Event()
    data object HeadDown : G1Event()
    data object TouchpadTripleTap : G1Event()
    data object Worn : G1Event()
    data object NotWorn : G1Event()
    data object InCaseLidOpen : G1Event()

    data class GlassesSideCharging(val isCharging: Boolean) : G1Event()
    data class GlassesSideBatteryLevel(val level: Int) : G1Event()

    data object InCaseLidClosedCharging : G1Event()

    data class CaseCharging(val isCharging: Boolean) : G1Event()
    data class CaseBatteryLevel(val level: Int) : G1Event()

    data object BlePairedSuccess : G1Event()
    data object RightTouchpadGesture : G1Event()
    data object LeftTouchpadPressedHeld : G1Event()
    data object LeftTouchpadReleased : G1Event()
    data object OpenDashboard : G1Event()
    data object CloseDashboard : G1Event()
    data object TranslateTranscribeDoubleTap : G1Event()

    // Added to route the 0x21 QuickNotePacket we implemented in the protocol file
    data class QuickNote(val isPressed: Boolean) : G1Event()
}

class G1EventListener(private val g1: G1) {
    val events: Flow<G1Event> = g1.deviceEvents
}
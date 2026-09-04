package com.g1.companion.v2.core

sealed class G1Event {
    object TouchpadDoubleTap : G1Event()
    object TouchpadSingleTap : G1Event()
    object HeadUp : G1Event()
    object HeadDown : G1Event()
    object TouchpadTripleTap : G1Event()
    object Worn : G1Event()
    object NotWorn : G1Event()
    object InCaseLidOpen : G1Event()
    data class GlassesSideCharging(val isCharging: Boolean) : G1Event()
    data class GlassesSideBatteryLevel(val level: Int) : G1Event()
    object InCaseLidClosedCharging : G1Event()
    data class CaseCharging(val isCharging: Boolean) : G1Event()
    data class CaseBatteryLevel(val level: Int) : G1Event()
    object BlePairedSuccess : G1Event()
    object RightTouchpadGesture : G1Event()
    object LeftTouchpadPressedHeld : G1Event()
    object LeftTouchpadReleased : G1Event()
    object OpenDashboard : G1Event()
    object CloseDashboard : G1Event()
    object TranslateTranscribeDoubleTap : G1Event()
}

interface G1EventListener {
    fun onConnectionStateChanged(state: G1.ConnectionState)
    fun onBatteryLevelChanged(level: Int)
    fun onEvent(event: G1Event)
}

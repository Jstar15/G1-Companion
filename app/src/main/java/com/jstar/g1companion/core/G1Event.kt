package com.jstar.g1companion.core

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
}
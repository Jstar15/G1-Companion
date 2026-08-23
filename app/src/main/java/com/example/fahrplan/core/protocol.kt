package com.example.fahrplan.core

// bluetooth device name ---------------------------------------------------------------------------

const val DEVICE_NAME_PREFIX = "Even G1_"

// hardware ids ------------------------------------------------------------------------------------

const val UART_SERVICE_UUID = "6E400001-B5A3-F393-E0A9-E50E24DCCA9E"
const val UART_WRITE_CHARACTERISTIC_UUID = "6E400002-B5A3-F393-E0A9-E50E24DCCA9E"
const val UART_READ_CHARACTERISTIC_UUID = "6E400003-B5A3-F393-E0A9-E50E24DCCA9E"

// request protocol --------------------------------------------------------------------------------

enum class OutgoingPacketType(val label: String) {
    EXIT("EXIT"),                                                                             // x18
    GET_BATTERY_LEVEL("GET_BATTERY_LEVEL"),                                                   // x2C
    SEND_AI_RESULT("SEND_AI_RESULT"),                                                         // x4E
    MICROPHONE("MICROPHONE"),                                                                 // x0E

    MICROPHONE_HEAD_LIFT("MICROPHONE_HEAD_LIFT"),
    GLASSES_WEAR("GLASSES_WEAR"),
    SILENT_MODE("SILENT_MODE"),
    GET_SILENT_MODE("GET_SILENT_MODE"),
    ;
    override fun toString() = label
}

// still unmapped ------------------------------------------

//    BRIGHTNESS(0x01),
// x02 -- antishake?
//    SILENT_MODE(0x03),
//    SETUP(0x04),
// x05 -- turn on and off logging?
//    SHOW_DASHBOARD(0x06),
// x07 -- start countdown?
// x08
//    TELEPROMPTER(0x09),
//    NAVIGATION(0x0A),
//    HEADUP_ANGLE(0x0B),
// x0C
// x0D -- translation related?
//    MICROPHONE(0x0E),
// x0F -- translation related?
// x10-0x14
//    BMP(0x15),
//    CRC(0x16),
// x17-0x1D
//    ADD_QUICK_NOTE(0x1E),
// x1F-0x20
//    QUICK_NOTE(0x21),
//    DASHBOARD(0x22),
//    FIRMWARE(0x23),
// x24
//    HEARTBEAT(0x25),
//    DASHBOARD_POSITION(0x26),
//    GLASS_WEARING(0x27),
// x28-0x2B
//    NOTIFICATION(0x4B),
// x4C
//    INITIALIZE(0x4D),
// x4F-0xF0
//    RECEIVE_MIC_DATA(0xF1.toByte()),
// xF2-0xF4
//    START_AI(0xF5.toByte()),

// response protocol -------------------------------------------------------------------------------

internal fun hasFirst(byte: Byte): (ByteArray) -> Boolean = { bytes ->
    bytes.isNotEmpty() && bytes[0] == byte
}

internal fun hasFirstTwo(first: Byte, second: Byte): (ByteArray) -> Boolean = { bytes ->
    bytes.size > 1 && bytes[0] == first && bytes[1] == second
}

enum class IncomingPacketType(
    val label: String,
    val isType: (bytes: ByteArray) -> Boolean,
    val factory: (bytes: ByteArray) -> (IncomingPacket?)
) {
    EXIT("EXIT", hasFirst(0x18), { ExitResponsePacket(it) }),
    GLASSES_BATTERY_LEVEL("GLASSES_BATTERY_LEVEL", hasFirstTwo(0x2C, 0x66), { BatteryLevelResponsePacket(it) }),
    AI_RESULT_RECEIVED("AI_RESULT_RECEIVED", hasFirst(0x4E), { SendTextResponsePacket(it) }),
    MIC_DATA("MIC_DATA", hasFirst(0xF1.toByte()), { MicDataPacket(it) }),

    // NEW: Listen for the 0x21 TouchBar packet
    QUICK_NOTE_TRIGGER("QUICK_NOTE_TRIGGER", hasFirst(0x21), { QuickNotePacket(it) }),

    DEVICE_EVENT("DEVICE_EVENT", hasFirst(0xF5.toByte()), { DeviceEventPacket(it) }),
    SILENT_MODE_STATE("SILENT_MODE_STATE", hasFirstTwo(0x2B, 0x69), { SilentModeResponsePacket(it) }),
    ;
    override fun toString() = label
}

// outgoing ////////////////////////////////////////////////////////////////////////////////////////

abstract class OutgoingPacket(
    val type: OutgoingPacketType,
    val bytes: ByteArray = byteArrayOf()
)

// exit

class ExitRequestPacket: OutgoingPacket(
    OutgoingPacketType.EXIT,
    byteArrayOf(0x18)
)

// battery level request

class BatteryLevelRequestPacket: OutgoingPacket(
    OutgoingPacketType.GET_BATTERY_LEVEL,
    byteArrayOf(0x2C)
)

// start even ai mode (wakes hardware)

class StartAIPacket(
    text: String = "Listening...",
    pageNumber: Int = 1,
    maxPages: Int = 1
): OutgoingPacket(
    OutgoingPacketType.SEND_AI_RESULT,
    byteArrayOf(
        0x4E.toByte(),
        0x00.toByte(),
        0x01.toByte(),
        0x00.toByte(),
        0x31.toByte(), // <--- 0x31 is the magic Native AI Mode byte
        0x00.toByte(),
        0x00.toByte(),
        pageNumber.toByte(),
        maxPages.toByte()
    ).plus(
        text.encodeToByteArray()
    )
)

// send text

class SendTextPacket(
    text: String,
    pageNumber: Int,
    maxPages: Int
): OutgoingPacket(
    OutgoingPacketType.SEND_AI_RESULT,
    byteArrayOf(
        0x4E.toByte(),
        0x00.toByte(),
        0x01.toByte(),
        0x00.toByte(),
        0x71.toByte(), // <--- 0x71 is the standard text display mode
        0x00.toByte(),
        0x00.toByte(),
        pageNumber.toByte(),
        maxPages.toByte()
    ).plus(
        text.encodeToByteArray()
    )
)

// microphone

class MicRequestPacket(enabled: Boolean): OutgoingPacket(
    OutgoingPacketType.MICROPHONE,
    byteArrayOf(
        0x0E.toByte(),
        0x00.toByte(),
        0x01.toByte(),
        0x00.toByte(),
        0x00.toByte(),
        0x00.toByte(),
        0x00.toByte(),
        0x00.toByte(),
        if(enabled) 0x01.toByte() else 0x00.toByte()
    )
)

class MicHeadLiftRequestPacket(disableHeadLiftMic: Boolean) : OutgoingPacket(
    OutgoingPacketType.MICROPHONE_HEAD_LIFT,
    byteArrayOf(
        0x26.toByte(),
        0x06.toByte(),
        0x00.toByte(),
        0x00.toByte(),
        0x08.toByte(),
        if (!disableHeadLiftMic) 0x01.toByte() else 0x00.toByte()
    )
)

class GlassesWearRequestPacket(enabled: Boolean) : OutgoingPacket(
    OutgoingPacketType.GLASSES_WEAR,
    byteArrayOf(
        0xF5.toByte(),
        0x17.toByte()
    )
)

class SilentModeRequestPacket(enabled: Boolean) : OutgoingPacket(
    OutgoingPacketType.SILENT_MODE,
    byteArrayOf(
        0x03.toByte(),
        if (enabled) 0x0C.toByte() else 0x0A.toByte()
    )
)

class SilentModeQueryPacket : OutgoingPacket(
    OutgoingPacketType.GET_SILENT_MODE,
    byteArrayOf(0x2B.toByte())
)

// incoming ////////////////////////////////////////////////////////////////////////////////////////

abstract class IncomingPacket(val type: IncomingPacketType, val bytes: ByteArray, val responseTo: OutgoingPacketType? = null) {
    companion object {
        fun fromBytes(bytes: ByteArray): IncomingPacket? =
            IncomingPacketType.entries.firstOrNull { it.isType(bytes) }?.factory?.invoke(bytes)
    }
}

// exit

class ExitResponsePacket(bytes: ByteArray): IncomingPacket(
    IncomingPacketType.EXIT,
    bytes,
    OutgoingPacketType.EXIT
)

// battery level

class BatteryLevelResponsePacket(bytes: ByteArray): IncomingPacket(
    IncomingPacketType.GLASSES_BATTERY_LEVEL,
    bytes,
    OutgoingPacketType.GET_BATTERY_LEVEL
) {
    val level = bytes[2].toInt()
    override fun toString(): String {
        return "${type} => ${level}%"
    }
}

// send text

class SendTextResponsePacket(bytes: ByteArray): IncomingPacket(
    IncomingPacketType.AI_RESULT_RECEIVED,
    bytes,
    OutgoingPacketType.SEND_AI_RESULT
)

// mic data

class MicDataPacket(bytes: ByteArray): IncomingPacket(
    IncomingPacketType.MIC_DATA,
    bytes
) {
    // Byte 0: F1, Byte 1: Sequence Number, Bytes 2+: Audio Data
    val data = bytes.copyOfRange(2, bytes.size)
}

// NEW: Quick Note (TouchBar) Packet
class QuickNotePacket(bytes: ByteArray): IncomingPacket(
    IncomingPacketType.QUICK_NOTE_TRIGGER,
    bytes
) {
    // Byte 0: 0x21
    // Byte 2: State (0x01 = pressed, 0x00 = released)
    val isPressed = bytes.size > 2 && bytes[2] == 0x01.toByte()
}

class SilentModeResponsePacket(bytes: ByteArray) : IncomingPacket(
    IncomingPacketType.SILENT_MODE_STATE,
    bytes,
    OutgoingPacketType.GET_SILENT_MODE
) {
    // 2B 69 0C XX = ON, 2B 69 0A XX = OFF
    val isEnabled = bytes.size > 2 && bytes[2] == 0x0C.toByte()
}

class DeviceEventPacket(bytes: ByteArray) : IncomingPacket(
    IncomingPacketType.DEVICE_EVENT,
    bytes
) {
    val sub = if (bytes.size > 1) bytes[1] else 0x00.toByte()
    val payload = if (bytes.size > 2) bytes[2] else 0x00.toByte()

    fun toEvent(): G1Event? {
        return when (sub) {
            0x00.toByte() -> G1Event.TouchpadDoubleTap
            0x01.toByte() -> G1Event.TouchpadSingleTap
            0x02.toByte() -> G1Event.HeadUp
            0x03.toByte() -> G1Event.HeadDown
            0x04.toByte(), 0x05.toByte() -> G1Event.TouchpadTripleTap
            0x06.toByte() -> G1Event.Worn
            0x07.toByte() -> G1Event.NotWorn
            0x08.toByte() -> G1Event.InCaseLidOpen
            0x09.toByte() -> G1Event.GlassesSideCharging(payload == 0x01.toByte())
            0x0A.toByte() -> G1Event.GlassesSideBatteryLevel(payload.toInt())
            0x0B.toByte() -> G1Event.InCaseLidClosedCharging
            0x0E.toByte() -> G1Event.CaseCharging(payload == 0x01.toByte())
            0x0F.toByte() -> G1Event.CaseBatteryLevel(payload.toInt())
            0x11.toByte() -> G1Event.BlePairedSuccess
            0x12.toByte() -> G1Event.RightTouchpadGesture
            0x17.toByte() -> G1Event.LeftTouchpadPressedHeld
            0x18.toByte() -> G1Event.LeftTouchpadReleased
            0x1E.toByte() -> G1Event.OpenDashboard
            0x1F.toByte() -> G1Event.CloseDashboard
            0x20.toByte() -> G1Event.TranslateTranscribeDoubleTap
            else -> null
        }
    }
}

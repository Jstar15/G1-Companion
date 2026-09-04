package com.g1.companion.v2.core

const val DEVICE_NAME_PREFIX = "Even G1_"
const val UART_SERVICE_UUID = "6E400001-B5A3-F393-E0A9-E50E24DCCA9E"
const val UART_WRITE_CHARACTERISTIC_UUID = "6E400002-B5A3-F393-E0A9-E50E24DCCA9E"
const val UART_READ_CHARACTERISTIC_UUID = "6E400003-B5A3-F393-E0A9-E50E24DCCA9E"

const val BMP_COMMAND: Byte = 0x15
const val BMP_CRC_COMMAND: Byte = 0x16
const val BMP_END_COMMAND: Byte = 0x20
const val BMP_PACKET_DATA_SIZE = 194
val BMP_STORAGE_ADDRESS = byteArrayOf(0x00, 0x1C, 0x00, 0x00)

enum class OutgoingPacketType(val label: String) {
    EXIT("EXIT"),
    GET_BATTERY_LEVEL("GET_BATTERY_LEVEL"),
    SEND_AI_RESULT("SEND_AI_RESULT"),
    SILENT_MODE("SILENT_MODE"),
    GET_SILENT_MODE("GET_SILENT_MODE"),
    MICROPHONE_HEAD_LIFT("MICROPHONE_HEAD_LIFT"),
    SEND_BMP("SEND_BMP"),
    SEND_BMP_END("SEND_BMP_END"),
    SEND_BMP_CRC("SEND_BMP_CRC");

    override fun toString() = label
}

abstract class OutgoingPacket(
    val type: OutgoingPacketType,
    val bytes: ByteArray = byteArrayOf()
)

class ExitRequestPacket : OutgoingPacket(OutgoingPacketType.EXIT, byteArrayOf(0x18))
class BatteryLevelRequestPacket : OutgoingPacket(OutgoingPacketType.GET_BATTERY_LEVEL, byteArrayOf(0x2C))
class SilentModeQueryPacket : OutgoingPacket(OutgoingPacketType.GET_SILENT_MODE, byteArrayOf(0x2B, 0x69.toByte()))
class SilentModeRequestPacket(enable: Boolean) : OutgoingPacket(OutgoingPacketType.SILENT_MODE, byteArrayOf(0x2B, if (enable) 0x01 else 0x00))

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

class SendTextPacket(
    text: String,
    pageNumber: Int = 1,
    maxPages: Int = 1
) : OutgoingPacket(
    OutgoingPacketType.SEND_AI_RESULT,
    byteArrayOf(
        0x4E.toByte(),
        0x00.toByte(),
        0x01.toByte(),
        0x00.toByte(),
        0x71.toByte(),
        0x00.toByte(),
        0x00.toByte(),
        pageNumber.toByte(),
        maxPages.toByte()
    ).plus(text.toByteArray(Charsets.UTF_8))
)

class SendBitmapPacket(
    val sequence: Int,
    data: ByteArray,
    firstPacket: Boolean
) : OutgoingPacket(
    OutgoingPacketType.SEND_BMP,
    byteArrayOf(BMP_COMMAND, (sequence and 0xFF).toByte())
        .plus(if (firstPacket) BMP_STORAGE_ADDRESS else byteArrayOf())
        .plus(data)
)

class BitmapEndPacket : OutgoingPacket(OutgoingPacketType.SEND_BMP_END, byteArrayOf(BMP_END_COMMAND, 0x0D, 0x0E))
class BitmapCrcPacket(crc: Long) : OutgoingPacket(
    OutgoingPacketType.SEND_BMP_CRC,
    byteArrayOf(
        BMP_CRC_COMMAND,
        ((crc ushr 24) and 0xFF).toByte(),
        ((crc ushr 16) and 0xFF).toByte(),
        ((crc ushr 8) and 0xFF).toByte(),
        (crc and 0xFF).toByte()
    )
)

abstract class IncomingPacket(val type: IncomingPacketType, val rawBytes: ByteArray) {
    var responseTo: OutgoingPacketType? = null
}

enum class IncomingPacketType(
    val label: String,
    val isType: (bytes: ByteArray) -> Boolean,
    val factory: (bytes: ByteArray) -> IncomingPacket?
) {
    EXIT("EXIT", { it.isNotEmpty() && it[0] == 0x18.toByte() }, { ExitResponsePacket(it) }),
    GLASSES_BATTERY_LEVEL("GLASSES_BATTERY_LEVEL", { it.size > 1 && it[0] == 0x2C.toByte() && it[1] == 0x66.toByte() }, { BatteryLevelResponsePacket(it) }),
    AI_RESULT_RECEIVED("AI_RESULT_RECEIVED", { it.isNotEmpty() && it[0] == 0x4E.toByte() }, { SendTextResponsePacket(it) }),
    MIC_DATA("MIC_DATA", { it.isNotEmpty() && it[0] == 0xF1.toByte() }, { MicDataPacket(it) }),
    QUICK_NOTE_TRIGGER("QUICK_NOTE_TRIGGER", { it.isNotEmpty() && it[0] == 0x21.toByte() }, { QuickNotePacket(it) }),
    DEVICE_EVENT("DEVICE_EVENT", { it.isNotEmpty() && it[0] == 0xF5.toByte() }, { DeviceEventPacket(it) }),
    SILENT_MODE_STATE("SILENT_MODE_STATE", { it.size > 1 && it[0] == 0x2B.toByte() && it[1] == 0x69.toByte() }, { SilentModeResponsePacket(it) }),
    GENERIC_SUCCESS("GENERIC_SUCCESS", { it.isNotEmpty() && it[0] == 0xC9.toByte() }, { GenericSuccessResponsePacket(it) }),
    BMP_END_RESPONSE("BMP_END_RESPONSE", { it.isNotEmpty() && it[0] == 0x20.toByte() }, { BitmapEndResponsePacket(it) });

    companion object {
        fun fromBytes(bytes: ByteArray): IncomingPacket? {
            val entry = entries.firstOrNull { it.isType(bytes) }
            return entry?.factory?.invoke(bytes)
        }
    }
}

class ExitResponsePacket(rawBytes: ByteArray) : IncomingPacket(IncomingPacketType.EXIT, rawBytes)
class BatteryLevelResponsePacket(rawBytes: ByteArray) : IncomingPacket(IncomingPacketType.GLASSES_BATTERY_LEVEL, rawBytes) {
    val level: Int = if (rawBytes.size >= 3) rawBytes[2].toInt() and 0xFF else 0
}
class SendTextResponsePacket(rawBytes: ByteArray) : IncomingPacket(IncomingPacketType.AI_RESULT_RECEIVED, rawBytes) {
    init { responseTo = OutgoingPacketType.SEND_AI_RESULT }
}
class MicDataPacket(rawBytes: ByteArray) : IncomingPacket(IncomingPacketType.MIC_DATA, rawBytes) {
    val data: ByteArray = if (rawBytes.size > 1) rawBytes.copyOfRange(1, rawBytes.size) else byteArrayOf()
}
class QuickNotePacket(rawBytes: ByteArray) : IncomingPacket(IncomingPacketType.QUICK_NOTE_TRIGGER, rawBytes) {
    val isPressed: Boolean = rawBytes.size > 1 && rawBytes[1] == 0x01.toByte()
}
class SilentModeResponsePacket(rawBytes: ByteArray) : IncomingPacket(IncomingPacketType.SILENT_MODE_STATE, rawBytes) {
    val isEnabled: Boolean = rawBytes.size >= 3 && rawBytes[2] == 0x01.toByte()
}
class GenericSuccessResponsePacket(rawBytes: ByteArray) : IncomingPacket(IncomingPacketType.GENERIC_SUCCESS, rawBytes)
class BitmapEndResponsePacket(rawBytes: ByteArray) : IncomingPacket(IncomingPacketType.BMP_END_RESPONSE, rawBytes) {
    init { responseTo = OutgoingPacketType.SEND_BMP_END }
}

class DeviceEventPacket(rawBytes: ByteArray) : IncomingPacket(IncomingPacketType.DEVICE_EVENT, rawBytes) {
    val sub: Byte = if (rawBytes.size > 1) rawBytes[1] else 0
    val payload: Byte = if (rawBytes.size > 2) rawBytes[2] else 0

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

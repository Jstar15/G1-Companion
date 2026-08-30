package com.example.fahrplan.core

// bluetooth device name ---------------------------------------------------------------------------

const val DEVICE_NAME_PREFIX = "Even G1_"

// hardware ids ------------------------------------------------------------------------------------

const val UART_SERVICE_UUID = "6E400001-B5A3-F393-E0A9-E50E24DCCA9E"
const val UART_WRITE_CHARACTERISTIC_UUID = "6E400002-B5A3-F393-E0A9-E50E24DCCA9E"
const val UART_READ_CHARACTERISTIC_UUID = "6E400003-B5A3-F393-E0A9-E50E24DCCA9E"

// bmp protocol constants --------------------------------------------------------------------------

const val BMP_COMMAND: Byte = 0x15
const val BMP_CRC_COMMAND: Byte = 0x16
const val BMP_END_COMMAND: Byte = 0x20
const val BMP_PACKET_DATA_SIZE = 194
val BMP_STORAGE_ADDRESS = byteArrayOf(0x00, 0x1C, 0x00, 0x00)

// request protocol --------------------------------------------------------------------------------

enum class OutgoingPacketType(val label: String) {
    EXIT("EXIT"),                                                                             // x18
    GET_BATTERY_LEVEL("GET_BATTERY_LEVEL"),                                                   // x2C
    SEND_AI_RESULT("SEND_AI_RESULT"),                                                         // x4E

    MICROPHONE_HEAD_LIFT("MICROPHONE_HEAD_LIFT"),
    SILENT_MODE("SILENT_MODE"),
    GET_SILENT_MODE("GET_SILENT_MODE"),

    // Brightness protocol
    GET_BRIGHTNESS("GET_BRIGHTNESS"),                                                         // x29
    SET_BRIGHTNESS("SET_BRIGHTNESS"),                                                         // x01

    // Head up angle & calibration protocol
    GET_HEAD_UP_ANGLE("GET_HEAD_UP_ANGLE"),                                                   // x32
    SET_HEAD_UP_ANGLE("SET_HEAD_UP_ANGLE"),                                                   // x0B
    CALIBRATE_HEAD_UP("CALIBRATE_HEAD_UP"),                                                   // x10

    // Display height & depth protocol
    GET_DISPLAY_SETTINGS("GET_DISPLAY_SETTINGS"),                                             // x3B
    SET_DISPLAY_SETTINGS("SET_DISPLAY_SETTINGS"),                                             // x26

    // Notification protocol
    SEND_NOTIFICATION("SEND_NOTIFICATION"),                                                   // x4B
    CLEAR_NOTIFICATION("CLEAR_NOTIFICATION"),                                                 // x4C
    SET_NOTIFICATION_AUTO_DISPLAY("SET_NOTIFICATION_AUTO_DISPLAY"),                           // x4F

    // Bitmap protocol
    SEND_BMP("SEND_BMP"),
    SEND_BMP_END("SEND_BMP_END"),
    SEND_BMP_CRC("SEND_BMP_CRC"),

    // Teleprompter protocol (0x09)
    TELEPROMPTER_INIT("TELEPROMPTER_INIT"),
    TELEPROMPTER_SET_POS("TELEPROMPTER_SET_POS"),
    TELEPROMPTER_UPDATE_TEXT("TELEPROMPTER_UPDATE_TEXT"),
    TELEPROMPTER_NONE("TELEPROMPTER_NONE"),
    TELEPROMPTER_EXIT("TELEPROMPTER_EXIT"),

    ;
    override fun toString() = label
}

// response protocol -------------------------------------------------------------------------------

private fun hasFirst(byte: Byte): (ByteArray) -> Boolean = { bytes ->
    bytes.isNotEmpty() && bytes[0] == byte
}

private fun hasFirstTwo(first: Byte, second: Byte): (ByteArray) -> Boolean = { bytes ->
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
    QUICK_NOTE_TRIGGER("QUICK_NOTE_TRIGGER", hasFirst(0x21), { QuickNotePacket(it) }),
    DEVICE_EVENT("DEVICE_EVENT", hasFirst(0xF5.toByte()), { DeviceEventPacket(it) }),
    SILENT_MODE_STATE("SILENT_MODE_STATE", hasFirstTwo(0x2B, 0x69), { SilentModeResponsePacket(it) }),
    BRIGHTNESS_SETTINGS("BRIGHTNESS_SETTINGS", hasFirstTwo(0x29, 0x65), { BrightnessResponsePacket(it) }),
    HEAD_UP_ANGLE_SETTINGS("HEAD_UP_ANGLE_SETTINGS", hasFirstTwo(0x32.toByte(), 0xC9.toByte()), { HeadUpAngleResponsePacket(it) }),
    SET_HEAD_UP_ANGLE_RESPONSE("SET_HEAD_UP_ANGLE_RESPONSE", hasFirst(0x0B.toByte()), { SetHeadUpAngleResponsePacket(it) }),
    CALIBRATE_HEAD_UP_RESPONSE("CALIBRATE_HEAD_UP_RESPONSE", hasFirst(0x10.toByte()), { CalibrateHeadUpResponsePacket(it) }),
    DISPLAY_SETTINGS_RESPONSE("DISPLAY_SETTINGS_RESPONSE", hasFirst(0x3B.toByte()), { DisplaySettingsResponsePacket(it) }),
    SET_DISPLAY_SETTINGS_RESPONSE("SET_DISPLAY_SETTINGS_RESPONSE", hasFirst(0x26.toByte()), { SetDisplaySettingsResponsePacket(it) }),
    NOTIFICATION_RESPONSE("NOTIFICATION_RESPONSE", hasFirst(0x4B.toByte()), { NotificationResponsePacket(it) }),
    CLEAR_NOTIFICATION_RESPONSE("CLEAR_NOTIFICATION_RESPONSE", hasFirst(0x4C.toByte()), { ClearNotificationResponsePacket(it) }),
    SET_NOTIFICATION_AUTO_DISPLAY_RESPONSE("SET_NOTIFICATION_AUTO_DISPLAY_RESPONSE", hasFirst(0x4F.toByte()), { SetNotificationAutoDisplayResponsePacket(it) }),
    GENERIC_SUCCESS("GENERIC_SUCCESS", hasFirst(0xC9.toByte()), { GenericSuccessResponsePacket(it) }),

    // NEW: Listen for the 0x20 BMP End packet
    BMP_END_RESPONSE("BMP_END_RESPONSE", hasFirst(0x20), { BitmapEndResponsePacket(it) }),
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

// -----------------------------------------------------------------------------------------------
// BITMAP
// -----------------------------------------------------------------------------------------------

/**
 * 0x15 bitmap data packet.
 *
 * First packet:
 *
 *   15 seq 00 1C 00 00 <194 bytes>
 *
 * Subsequent packets:
 *
 *   15 seq <194 bytes>
 *
 * The storage address is NOT included in subsequent packets.
 */
class SendBitmapPacket(
    val sequence: Int,
    data: ByteArray,
    firstPacket: Boolean
) : OutgoingPacket(
    OutgoingPacketType.SEND_BMP,

    byteArrayOf(
        BMP_COMMAND,
        (sequence and 0xFF).toByte()
    ).plus(
        if (firstPacket) BMP_STORAGE_ADDRESS else byteArrayOf()
    ).plus(
        data
    )
) {
    init {
        require(sequence in 0..255) {
            "Bitmap sequence must be 0..255"
        }

        require(data.size <= BMP_PACKET_DATA_SIZE) {
            "Bitmap packet contains ${data.size} bytes; maximum is $BMP_PACKET_DATA_SIZE"
        }

        require(!firstPacket || sequence == 0) {
            "The first bitmap packet must have sequence 0"
        }
    }
}

/**
 * 0x20 0x0D 0x0E
 *
 * Sent after the final 0x15 packet.
 */
class BitmapEndPacket : OutgoingPacket(
    OutgoingPacketType.SEND_BMP_END,
    byteArrayOf(
        BMP_END_COMMAND,
        0x0D,
        0x0E
    )
)

/**
 * 0x16 + CRC32/XZ in big-endian order.
 *
 * CRC is calculated over:
 *
 *     00 1C 00 00 + complete BMP data
 *
 * NOT over the 0x15 packet headers.
 */
class BitmapCrcPacket(
    crc: Long
) : OutgoingPacket(
    OutgoingPacketType.SEND_BMP_CRC,
    byteArrayOf(
        BMP_CRC_COMMAND,

        ((crc ushr 24) and 0xFF).toByte(),
        ((crc ushr 16) and 0xFF).toByte(),
        ((crc ushr 8) and 0xFF).toByte(),
        (crc and 0xFF).toByte()
    )
) {
    init {
        require(crc in 0..0xFFFFFFFFL) {
            "CRC must be an unsigned 32-bit value"
        }
    }
}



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

// -----------------------------------------------------------------------------------------------
// BRIGHTNESS (0x29 / 0x01)
// -----------------------------------------------------------------------------------------------

/**
 * 0x29: Get Brightness Settings
 * Sent to Right side. Response is 0x29 0x65 <brightness_0..42> <auto_0_or_1>
 */
class GetBrightnessRequestPacket : OutgoingPacket(
    OutgoingPacketType.GET_BRIGHTNESS,
    byteArrayOf(0x29.toByte())
)

/**
 * 0x01: Set Brightness Settings
 * Sent to Right side. Payload: 0x01 <brightness_0..42> <auto_0_or_1>
 */
class SetBrightnessRequestPacket(
    brightness: Int,
    autoBrightness: Boolean
) : OutgoingPacket(
    OutgoingPacketType.SET_BRIGHTNESS,
    byteArrayOf(
        0x01.toByte(),
        brightness.coerceIn(0, 42).toByte(),
        if (autoBrightness) 0x01.toByte() else 0x00.toByte()
    )
)

// -----------------------------------------------------------------------------------------------
// HEAD UP ANGLE & CALIBRATION (0x32 / 0x0B / 0x10)
// -----------------------------------------------------------------------------------------------

/**
 * 0x32: Get Headup Activation Angle Settings
 * Sent to Right side. Response is 0x32 0xC9 <angle_0..66>
 */
class GetHeadUpAngleRequestPacket : OutgoingPacket(
    OutgoingPacketType.GET_HEAD_UP_ANGLE,
    byteArrayOf(0x32.toByte())
)

/**
 * 0x0B: Set Head Up Angle Settings
 * Sent to Right side. Payload: 0x0B <angle_0..3C> 0x01
 */
class SetHeadUpAngleRequestPacket(
    angle: Int
) : OutgoingPacket(
    OutgoingPacketType.SET_HEAD_UP_ANGLE,
    byteArrayOf(
        0x0B.toByte(),
        angle.coerceIn(0, 60).toByte(),
        0x01.toByte()
    )
)

/**
 * 0x10: Set Head Up Calibration Settings
 * Subcommands: 0x01 = Clear, 0x02 = Set. Sent to Right side.
 */
class CalibrateHeadUpRequestPacket(
    subcommand: Int // 1 = Clear, 2 = Set
) : OutgoingPacket(
    OutgoingPacketType.CALIBRATE_HEAD_UP,
    byteArrayOf(
        0x10.toByte(),
        subcommand.toByte()
    )
)

// -----------------------------------------------------------------------------------------------
// DISPLAY HEIGHT & DEPTH (0x3B / 0x26)
// -----------------------------------------------------------------------------------------------

/**
 * 0x3B: Get Display Settings
 * Sent to Right side.
 */
class GetDisplaySettingsRequestPacket : OutgoingPacket(
    OutgoingPacketType.GET_DISPLAY_SETTINGS,
    byteArrayOf(0x3B.toByte())
)

/**
 * 0x26: Set Display Settings
 * Header: 26 | Size: 08 | Pad: 00 | Seq: 00-FF | SubCommand: 02 | Preview: 00/01 | Height: 00-08 | Depth: 01-09
 * Sent to Right side.
 */
class SetDisplaySettingsPacket(
    sequence: Int,
    preview: Boolean,
    height: Int,
    depth: Int
) : OutgoingPacket(
    OutgoingPacketType.SET_DISPLAY_SETTINGS,
    byteArrayOf(
        0x26.toByte(),
        0x08.toByte(),
        0x00.toByte(),
        (sequence and 0xFF).toByte(),
        0x02.toByte(),
        if (preview) 0x01.toByte() else 0x00.toByte(),
        height.coerceIn(0, 8).toByte(),
        depth.coerceIn(1, 9).toByte()
    )
)

// -----------------------------------------------------------------------------------------------
// NOTIFICATIONS (0x4B / 0x4C / 0x4F)
// -----------------------------------------------------------------------------------------------

/**
 * 0x4B: Send Notification
 * Sent to Left side. Payload: 4B | Pad (00) | Chunk Count | Chunk Index | JSON Chunk (max 180 bytes)
 */
class SendNotificationChunkPacket(
    chunkCount: Int,
    chunkIndex: Int,
    payload: ByteArray
) : OutgoingPacket(
    OutgoingPacketType.SEND_NOTIFICATION,
    byteArrayOf(
        0x4B.toByte(),
        0x00.toByte(),
        chunkCount.coerceIn(1, 255).toByte(),
        chunkIndex.coerceIn(0, 255).toByte()
    ).plus(payload)
)

/**
 * 0x4C: Clear Notification
 * Sent to Left side. Payload: 4C | 32-bit msg_id (4 bytes big-endian)
 */
class ClearNotificationPacket(
    msgId: Int
) : OutgoingPacket(
    OutgoingPacketType.CLEAR_NOTIFICATION,
    byteArrayOf(
        0x4C.toByte(),
        ((msgId ushr 24) and 0xFF).toByte(),
        ((msgId ushr 16) and 0xFF).toByte(),
        ((msgId ushr 8) and 0xFF).toByte(),
        (msgId and 0xFF).toByte()
    )
)

/**
 * 0x4F: Set Notification Auto Display Settings
 * Sent to Both sides. Payload: 4F | Enable/Disable (00/01) | Display Timeout in seconds (00~FF)
 */
class SetNotificationAutoDisplayPacket(
    enabled: Boolean,
    timeoutSeconds: Int
) : OutgoingPacket(
    OutgoingPacketType.SET_NOTIFICATION_AUTO_DISPLAY,
    byteArrayOf(
        0x4F.toByte(),
        if (enabled) 0x01.toByte() else 0x00.toByte(),
        timeoutSeconds.coerceIn(0, 255).toByte()
    )
)

// -----------------------------------------------------------------------------------------------
// TELEPROMPTER (0x09)
// -----------------------------------------------------------------------------------------------

/**
 * 0x09 0x01: Init / Set Text
 */
class TeleprompterInitPacket(
    text: String,
    pageNumber: Int = 1,
    maxPages: Int = 1
) : OutgoingPacket(
    OutgoingPacketType.TELEPROMPTER_INIT,
    byteArrayOf(
        0x09.toByte(),
        0x00.toByte(),
        0x01.toByte(),
        0x00.toByte(),
        0x01.toByte(), // Subcommand 01: Init / Set Text
        0x00.toByte(),
        0x00.toByte(),
        pageNumber.toByte(),
        maxPages.toByte()
    ).plus(
        text.encodeToByteArray()
    )
)

/**
 * 0x09 0x02: Set Position
 */
class TeleprompterSetPositionPacket(
    position: Int
) : OutgoingPacket(
    OutgoingPacketType.TELEPROMPTER_SET_POS,
    byteArrayOf(
        0x09.toByte(),
        0x00.toByte(),
        0x01.toByte(),
        0x00.toByte(),
        0x02.toByte(), // Subcommand 02: Set Position
        0x00.toByte(),
        0x00.toByte(),
        ((position ushr 8) and 0xFF).toByte(),
        (position and 0xFF).toByte()
    )
)

/**
 * 0x09 0x03: Update Text
 */
class TeleprompterUpdateTextPacket(
    text: String,
    pageNumber: Int = 1,
    maxPages: Int = 1
) : OutgoingPacket(
    OutgoingPacketType.TELEPROMPTER_UPDATE_TEXT,
    byteArrayOf(
        0x09.toByte(),
        0x00.toByte(),
        0x01.toByte(),
        0x00.toByte(),
        0x03.toByte(), // Subcommand 03: Update Text
        0x00.toByte(),
        0x00.toByte(),
        pageNumber.toByte(),
        maxPages.toByte()
    ).plus(
        text.encodeToByteArray()
    )
)

/**
 * 0x09 0x04: None
 */
class TeleprompterNonePacket : OutgoingPacket(
    OutgoingPacketType.TELEPROMPTER_NONE,
    byteArrayOf(
        0x09.toByte(),
        0x00.toByte(),
        0x01.toByte(),
        0x00.toByte(),
        0x04.toByte(), // Subcommand 04: None
        0x00.toByte(),
        0x00.toByte(),
        0x01.toByte(),
        0x01.toByte()
    )
)

/**
 * 0x09 0x05: Exit
 */
class TeleprompterExitPacket : OutgoingPacket(
    OutgoingPacketType.TELEPROMPTER_EXIT,
    byteArrayOf(
        0x09.toByte(),
        0x00.toByte(),
        0x01.toByte(),
        0x00.toByte(),
        0x05.toByte(), // Subcommand 05: Exit
        0x00.toByte(),
        0x00.toByte(),
        0x01.toByte(),
        0x01.toByte()
    )
)

// incoming ////////////////////////////////////////////////////////////////////////////////////////

// Bitmap end response

class BitmapEndResponsePacket(
    bytes: ByteArray
) : IncomingPacket(
    IncomingPacketType.BMP_END_RESPONSE,
    bytes,
    OutgoingPacketType.SEND_BMP_END
)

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

// Quick Note (TouchBar) Packet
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

class BrightnessResponsePacket(bytes: ByteArray) : IncomingPacket(
    IncomingPacketType.BRIGHTNESS_SETTINGS,
    bytes,
    OutgoingPacketType.GET_BRIGHTNESS
) {
    // Byte 0: 0x29, Byte 1: 0x65, Byte 2: Brightness Value (0x00..0x2A), Byte 3: Auto Brightness (0x00 / 0x01)
    val brightness: Int = if (bytes.size > 2) (bytes[2].toInt() and 0xFF).coerceIn(0, 42) else 0
    val isAutoBrightnessEnabled: Boolean = if (bytes.size > 3) bytes[3] == 0x01.toByte() else false
}

class HeadUpAngleResponsePacket(bytes: ByteArray) : IncomingPacket(
    IncomingPacketType.HEAD_UP_ANGLE_SETTINGS,
    bytes,
    OutgoingPacketType.GET_HEAD_UP_ANGLE
) {
    // Header 0x32 | Success 0xC9 | Angle (00..42 hex = 0..66 deg)
    val angle: Int = if (bytes.size > 2) (bytes[2].toInt() and 0xFF).coerceIn(0, 66) else 0
}

class SetHeadUpAngleResponsePacket(bytes: ByteArray) : IncomingPacket(
    IncomingPacketType.SET_HEAD_UP_ANGLE_RESPONSE,
    bytes,
    OutgoingPacketType.SET_HEAD_UP_ANGLE
)

class CalibrateHeadUpResponsePacket(bytes: ByteArray) : IncomingPacket(
    IncomingPacketType.CALIBRATE_HEAD_UP_RESPONSE,
    bytes,
    OutgoingPacketType.CALIBRATE_HEAD_UP
)

class DisplaySettingsResponsePacket(bytes: ByteArray) : IncomingPacket(
    IncomingPacketType.DISPLAY_SETTINGS_RESPONSE,
    bytes,
    OutgoingPacketType.GET_DISPLAY_SETTINGS
) {
    // Header 0x3B | ... | Height (00-08) | Depth (01-09)
    val height: Int = if (bytes.size > 2) (bytes[2].toInt() and 0xFF).coerceIn(0, 8) else 4
    val depth: Int = if (bytes.size > 3) (bytes[3].toInt() and 0xFF).coerceIn(1, 9) else 5
}

class SetDisplaySettingsResponsePacket(bytes: ByteArray) : IncomingPacket(
    IncomingPacketType.SET_DISPLAY_SETTINGS_RESPONSE,
    bytes,
    OutgoingPacketType.SET_DISPLAY_SETTINGS
)

class NotificationResponsePacket(bytes: ByteArray) : IncomingPacket(
    IncomingPacketType.NOTIFICATION_RESPONSE,
    bytes,
    OutgoingPacketType.SEND_NOTIFICATION
)

class ClearNotificationResponsePacket(bytes: ByteArray) : IncomingPacket(
    IncomingPacketType.CLEAR_NOTIFICATION_RESPONSE,
    bytes,
    OutgoingPacketType.CLEAR_NOTIFICATION
)

class SetNotificationAutoDisplayResponsePacket(bytes: ByteArray) : IncomingPacket(
    IncomingPacketType.SET_NOTIFICATION_AUTO_DISPLAY_RESPONSE,
    bytes,
    OutgoingPacketType.SET_NOTIFICATION_AUTO_DISPLAY
)

class GenericSuccessResponsePacket(bytes: ByteArray) : IncomingPacket(
    IncomingPacketType.GENERIC_SUCCESS,
    bytes
)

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
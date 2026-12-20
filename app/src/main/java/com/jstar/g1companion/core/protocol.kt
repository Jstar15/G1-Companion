package com.jstar.g1companion.core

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
    TELEPROMPTER_PAGE("TELEPROMPTER_PAGE"),          // 09 01: init chunk (modeFlag 80/81/82)
    TELEPROMPTER_WINDOW("TELEPROMPTER_WINDOW"),      // 09 07: auto/AI scroll window chunk
    TELEPROMPTER_MANUAL_UPDATE("TELEPROMPTER_MANUAL_UPDATE"), // 09 03: manual scroll window chunk
    TELEPROMPTER_PAUSE("TELEPROMPTER_PAUSE"),        // 24 06: pause (01) / resume (00)
    TELEPROMPTER_TICK("TELEPROMPTER_TICK"),          // 25 04: 2s scroll progress heartbeat
    DASHBOARD_SETTINGS("DASHBOARD_SETTINGS"),        // 04 01 00: dashboard/notification JSON flags
    DASHBOARD_TIME_WEATHER("DASHBOARD_TIME_WEATHER"),// 06 16 .. 01: dashboard clock & weather sync
    DASHBOARD_LAYOUT("DASHBOARD_LAYOUT"),            // 06: dashboard layout / display mode
    DASHBOARD_CONTENT("DASHBOARD_CONTENT"),          // 06 0c: dashboard content slot
    DASHBOARD_NUDGE("DASHBOARD_NUDGE"),              // 22: display nudge after layout change
    DASHBOARD_QUICK_NOTE("DASHBOARD_QUICK_NOTE"),    // 1e: dashboard Quick Note slot text

    // Verified FW 1.6.6 Native Protocols (Translate, Transcribe, Even AI)
    WAKE_SYNC("WAKE_SYNC"),                                                                   // x39
    SESSION_INIT("SESSION_INIT"),                                                             // x50
    TRANSLATE_SET_LANG("TRANSLATE_SET_LANG"),                                                 // x1C
    TRANSLATE_TOP_TEXT("TRANSLATE_TOP_TEXT"),                                                 // x0F
    TRANSLATE_BOTTOM_TEXT("TRANSLATE_BOTTOM_TEXT"),                                           // x0D
    TRANSCRIBE_CTRL("TRANSCRIBE_CTRL"),                                                       // x52 sub 01
    TRANSCRIBE_TEXT("TRANSCRIBE_TEXT"),                                                       // x52 sub 02
    TRANSCRIBE_HEARTBEAT("TRANSCRIBE_HEARTBEAT"),                                             // x53
    AI_PREP("AI_PREP"),                                                                       // x56
    AI_CTRL("AI_CTRL"),                                                                       // x54 sub 01/02
    AI_STREAM_TEXT("AI_STREAM_TEXT"),                                                         // x54 sub 03
    AI_HEARTBEAT("AI_HEARTBEAT"),                                                             // x55
    MIC_CONTROL("MIC_CONTROL"),                                                               // x0E

    // Verified FW 1.6.6 Native Navigate Protocol (0x0A)
    NAV_CTRL("NAV_CTRL"),                                                                     // x0A sub 00/05
    NAV_TURN("NAV_TURN"),                                                                     // x0A sub 01
    NAV_MAP("NAV_MAP"),                                                                       // x0A sub 02
    NAV_HEARTBEAT("NAV_HEARTBEAT"),                                                           // x0A sub 04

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

    // Verified FW 1.6.6 Native Protocol ACKs
    WAKE_SYNC_RESPONSE("WAKE_SYNC_RESPONSE", hasFirst(0x39), { ProtocolAckPacket(it, IncomingPacketType.WAKE_SYNC_RESPONSE, OutgoingPacketType.WAKE_SYNC) }),
    SESSION_INIT_RESPONSE("SESSION_INIT_RESPONSE", hasFirst(0x50), { ProtocolAckPacket(it, IncomingPacketType.SESSION_INIT_RESPONSE, OutgoingPacketType.SESSION_INIT) }),
    TRANSLATE_SET_LANG_RESPONSE("TRANSLATE_SET_LANG_RESPONSE", hasFirst(0x1C), { ProtocolAckPacket(it, IncomingPacketType.TRANSLATE_SET_LANG_RESPONSE, OutgoingPacketType.TRANSLATE_SET_LANG) }),
    TRANSLATE_TOP_RESPONSE("TRANSLATE_TOP_RESPONSE", hasFirst(0x0F), { ProtocolAckPacket(it, IncomingPacketType.TRANSLATE_TOP_RESPONSE, OutgoingPacketType.TRANSLATE_TOP_TEXT) }),
    TRANSLATE_BOTTOM_RESPONSE("TRANSLATE_BOTTOM_RESPONSE", hasFirst(0x0D), { ProtocolAckPacket(it, IncomingPacketType.TRANSLATE_BOTTOM_RESPONSE, OutgoingPacketType.TRANSLATE_BOTTOM_TEXT) }),
    TRANSCRIBE_RESPONSE("TRANSCRIBE_RESPONSE", hasFirst(0x52), {
        val target = if (it.size > 4 && it[4] == 0x02.toByte()) OutgoingPacketType.TRANSCRIBE_TEXT else OutgoingPacketType.TRANSCRIBE_CTRL
        ProtocolAckPacket(it, IncomingPacketType.TRANSCRIBE_RESPONSE, target)
    }),
    TRANSCRIBE_HEARTBEAT_RESPONSE("TRANSCRIBE_HEARTBEAT_RESPONSE", hasFirst(0x53), { ProtocolAckPacket(it, IncomingPacketType.TRANSCRIBE_HEARTBEAT_RESPONSE, OutgoingPacketType.TRANSCRIBE_HEARTBEAT) }),
    AI_PREP_RESPONSE("AI_PREP_RESPONSE", hasFirst(0x56), { ProtocolAckPacket(it, IncomingPacketType.AI_PREP_RESPONSE, OutgoingPacketType.AI_PREP) }),
    AI_RESPONSE("AI_RESPONSE", hasFirst(0x54), {
        val target = if (it.size > 4 && it[4] == 0x03.toByte()) OutgoingPacketType.AI_STREAM_TEXT else OutgoingPacketType.AI_CTRL
        ProtocolAckPacket(it, IncomingPacketType.AI_RESPONSE, target)
    }),
    AI_HEARTBEAT_RESPONSE("AI_HEARTBEAT_RESPONSE", hasFirst(0x55), { ProtocolAckPacket(it, IncomingPacketType.AI_HEARTBEAT_RESPONSE, OutgoingPacketType.AI_HEARTBEAT) }),
    MIC_CONTROL_RESPONSE("MIC_CONTROL_RESPONSE", hasFirst(0x0E), { ProtocolAckPacket(it, IncomingPacketType.MIC_CONTROL_RESPONSE, OutgoingPacketType.MIC_CONTROL) }),
    NAV_RESPONSE("NAV_RESPONSE", hasFirst(0x0A), {
        val target = when (if (it.size > 4) it[4].toInt() and 0xFF else -1) {
            0x01 -> OutgoingPacketType.NAV_TURN
            0x02, 0x03 -> OutgoingPacketType.NAV_MAP
            0x04 -> OutgoingPacketType.NAV_HEARTBEAT
            else -> OutgoingPacketType.NAV_CTRL
        }
        ProtocolAckPacket(it, IncomingPacketType.NAV_RESPONSE, target)
    }),
    TELEPROMPTER_RESPONSE("TELEPROMPTER_RESPONSE", hasFirst(0x09), {
        val target = when (if (it.size > 4) it[4].toInt() and 0xFF else -1) {
            0x01 -> OutgoingPacketType.TELEPROMPTER_PAGE
            0x03 -> OutgoingPacketType.TELEPROMPTER_MANUAL_UPDATE
            0x05 -> OutgoingPacketType.TELEPROMPTER_EXIT
            0x07 -> OutgoingPacketType.TELEPROMPTER_WINDOW
            else -> OutgoingPacketType.TELEPROMPTER_PAGE
        }
        ProtocolAckPacket(it, IncomingPacketType.TELEPROMPTER_RESPONSE, target)
    }),
    TELEPROMPTER_PAUSE_RESPONSE("TELEPROMPTER_PAUSE_RESPONSE", hasFirst(0x24), {
        ProtocolAckPacket(it, IncomingPacketType.TELEPROMPTER_PAUSE_RESPONSE, OutgoingPacketType.TELEPROMPTER_PAUSE)
    }),
    TELEPROMPTER_TICK_RESPONSE("TELEPROMPTER_TICK_RESPONSE", hasFirst(0x25), {
        ProtocolAckPacket(it, IncomingPacketType.TELEPROMPTER_TICK_RESPONSE, OutgoingPacketType.TELEPROMPTER_TICK)
    }),
    DASHBOARD_SETTINGS_RESPONSE("DASHBOARD_SETTINGS_RESPONSE", hasFirst(0x04), { ProtocolAckPacket(it, IncomingPacketType.DASHBOARD_SETTINGS_RESPONSE, OutgoingPacketType.DASHBOARD_SETTINGS) }),
    DASHBOARD_RESPONSE("DASHBOARD_RESPONSE", hasFirst(0x06), {
        val target = when (if (it.size > 4) it[4].toInt() and 0xFF else -1) {
            0x01 -> OutgoingPacketType.DASHBOARD_TIME_WEATHER
            0x03 -> OutgoingPacketType.DASHBOARD_CONTENT
            0x06 -> OutgoingPacketType.DASHBOARD_LAYOUT
            else -> OutgoingPacketType.DASHBOARD_TIME_WEATHER
        }
        ProtocolAckPacket(it, IncomingPacketType.DASHBOARD_RESPONSE, target)
    }),
    DASHBOARD_NUDGE_RESPONSE("DASHBOARD_NUDGE_RESPONSE", hasFirst(0x22), { ProtocolAckPacket(it, IncomingPacketType.DASHBOARD_NUDGE_RESPONSE, OutgoingPacketType.DASHBOARD_NUDGE) }),
    DASHBOARD_QUICK_NOTE_RESPONSE("DASHBOARD_QUICK_NOTE_RESPONSE", hasFirst(0x1E), { ProtocolAckPacket(it, IncomingPacketType.DASHBOARD_QUICK_NOTE_RESPONSE, OutgoingPacketType.DASHBOARD_QUICK_NOTE) }),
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
        if (enabled) 0x0C.toByte() else 0x0A.toByte(),
        0x00.toByte()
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

/**
 * Native FW 1.6.6 Teleprompt mode flag (byte 10 of `0x09 sub=0x01`), verified against live
 * `com.even.g1` captures (2026-12-20).
 */
enum class TeleprompterModeWire(val flagByte: Byte) {
    AUTO(0x80.toByte()),
    MANUAL(0x81.toByte()),
    AI(0x82.toByte())
}

/**
 * Splits a teleprompter lens window into BLE chunks matching the official app's 1-based chunking
 * (chunks of <= [maxChunkBytes] UTF-8 bytes, splitting on newlines/spaces when possible).
 */
object TeleprompterChunker {
    const val DEFAULT_MAX_CHUNK_BYTES = 110

    fun splitWindow(text: String, maxChunkBytes: Int = DEFAULT_MAX_CHUNK_BYTES): List<String> {
        val cap = maxChunkBytes.coerceAtLeast(24)
        if (text.isEmpty()) return listOf(" ")
        val utf8Len = text.toByteArray(Charsets.UTF_8).size
        if (utf8Len <= cap) return listOf(text)

        val chunks = mutableListOf<String>()
        val lines = text.split("\n")
        val current = StringBuilder()

        fun flush() {
            if (current.isNotEmpty()) {
                chunks += current.toString()
                current.setLength(0)
            }
        }

        lines.forEachIndexed { idx, line ->
            val segment = if (idx < lines.lastIndex) "$line\n" else line
            val segBytes = segment.toByteArray(Charsets.UTF_8).size
            val curBytes = current.toString().toByteArray(Charsets.UTF_8).size

            if (curBytes > 0 && curBytes + segBytes > cap) {
                flush()
            }
            if (segBytes <= cap) {
                current.append(segment)
            } else {
                // Line itself exceeds cap: split safely on UTF-8 character boundaries
                var acc = StringBuilder()
                var accBytes = 0
                for (ch in segment) {
                    val chBytes = ch.toString().toByteArray(Charsets.UTF_8).size
                    if (accBytes > 0 && accBytes + chBytes > cap) {
                        chunks += acc.toString()
                        acc = StringBuilder()
                        accBytes = 0
                    }
                    acc.append(ch)
                    accBytes += chBytes
                }
                if (acc.isNotEmpty()) {
                    current.append(acc)
                }
            }
        }
        flush()
        return chunks.ifEmpty { listOf(" ") }
    }
}

/**
 * Native FW 1.6.6 Teleprompt Init chunk (`0x09 sub=0x01`):
 * `09 <len_u16_LE> <seq> 01 <totalChunks_u16_LE> <chunkIdx_u16_LE> 01 <modeFlag> <progressPct> <UTF-8>`
 */
class TeleprompterInitChunkPacket(
    val seq: Int,
    val totalChunks: Int,
    val chunkIndex: Int,
    val mode: TeleprompterModeWire,
    val progressPercent: Int,
    text: String
) : OutgoingPacket(
    OutgoingPacketType.TELEPROMPTER_PAGE,
    buildNativeTelepromptFrame(
        seq = seq,
        subcmd = 0x01,
        totalChunks = totalChunks,
        chunkIndex = chunkIndex,
        b9 = 0x01,
        b10 = mode.flagByte.toInt() and 0xFF,
        b11 = progressPercent.coerceIn(0, 100),
        text = text
    )
)

/**
 * Native FW 1.6.6 Teleprompt Scroll Update chunk:
 * - Auto / AI mode: `subcmd = 0x07`
 * - Manual mode:    `subcmd = 0x03`
 *
 * `09 <len_u16_LE> <seq> <subcmd> <totalChunks_u16_LE> <chunkIdx_u16_LE> <progressPct> 00 00 <UTF-8>`
 */
class TeleprompterUpdateChunkPacket(
    val seq: Int,
    val manual: Boolean,
    val totalChunks: Int,
    val chunkIndex: Int,
    val progressPercent: Int,
    text: String
) : OutgoingPacket(
    if (manual) OutgoingPacketType.TELEPROMPTER_MANUAL_UPDATE else OutgoingPacketType.TELEPROMPTER_WINDOW,
    buildNativeTelepromptFrame(
        seq = seq,
        subcmd = if (manual) 0x03 else 0x07,
        totalChunks = totalChunks,
        chunkIndex = chunkIndex,
        b9 = progressPercent.coerceIn(0, 100),
        b10 = 0x00,
        b11 = 0x00,
        text = text
    )
)

/**
 * Native FW 1.6.6 Teleprompt Pause / Resume (`0x24 sub=0x06`, 18 bytes):
 * - Pause:  `24 12 00 <seq> 06 01 00 00 00 00 00 00 00 00 03 00 00 00`
 * - Resume: `24 12 00 <seq> 06 00 00 00 00 00 00 00 00 00 04 00 00 00`
 */
class TeleprompterPausePacket(
    val seq: Int,
    val paused: Boolean
) : OutgoingPacket(
    OutgoingPacketType.TELEPROMPTER_PAUSE,
    byteArrayOf(
        0x24.toByte(),
        0x12.toByte(),
        0x00.toByte(),
        (seq and 0xFF).toByte(),
        0x06.toByte(),
        if (paused) 0x01.toByte() else 0x00.toByte(),
        0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        if (paused) 0x03.toByte() else 0x04.toByte(),
        0x00, 0x00, 0x00
    )
)

/**
 * Native FW 1.6.6 Teleprompt Exit (`0x09 sub=0x05`, 6 bytes):
 * `09 06 00 <seq> 05 01`
 */
class TeleprompterNativeExitPacket(
    val seq: Int
) : OutgoingPacket(
    OutgoingPacketType.TELEPROMPTER_EXIT,
    byteArrayOf(
        0x09.toByte(),
        0x06.toByte(),
        0x00.toByte(),
        (seq and 0xFF).toByte(),
        0x05.toByte(),
        0x01.toByte()
    )
)

private fun buildNativeTelepromptFrame(
    seq: Int,
    subcmd: Int,
    totalChunks: Int,
    chunkIndex: Int,
    b9: Int,
    b10: Int,
    b11: Int,
    text: String
): ByteArray {
    val body = text.toByteArray(Charsets.UTF_8)
    val total = 12 + body.size
    val frame = ByteArray(total)
    frame[0] = 0x09
    frame[1] = (total and 0xFF).toByte()
    frame[2] = ((total ushr 8) and 0xFF).toByte()
    frame[3] = (seq and 0xFF).toByte()
    frame[4] = (subcmd and 0xFF).toByte()
    frame[5] = (totalChunks and 0xFF).toByte()
    frame[6] = ((totalChunks ushr 8) and 0xFF).toByte()
    frame[7] = (chunkIndex and 0xFF).toByte()
    frame[8] = ((chunkIndex ushr 8) and 0xFF).toByte()
    frame[9] = (b9 and 0xFF).toByte()
    frame[10] = (b10 and 0xFF).toByte()
    frame[11] = (b11 and 0xFF).toByte()
    body.copyInto(frame, 12)
    return frame
}

/**
 * Teleprompter page packet, decoded from the original app's BLE traffic.
 *
 * Frame: `09 <len> 00 <seq> <cmdHi> <cmdLo> 00 <page> 00 <lines> <flagsHi> <flagsLo> <utf8 text>`
 * where cmd `01 02` loads a page (flags `80 00`) and cmd `07 02` pushes a seven-line scroll window.
 */
class TeleprompterPagePacket(
    val seq: Int,
    val page: Int,
    val lines: Int,
    val flags: Int,
    text: String
) : OutgoingPacket(
    OutgoingPacketType.TELEPROMPTER_PAGE,
    buildFrame(seq, page, lines, flags, text)
)

/**
 * Teleprompter scroll window (the original sends these every ~2 s while scrolling).
 */
class TeleprompterWindowPacket(
    val seq: Int,
    val page: Int,
    val lines: Int,
    text: String
) : OutgoingPacket(
    OutgoingPacketType.TELEPROMPTER_WINDOW,
    buildFrame(seq, page, lines, 0x0000, text, command = 0x07)
)

/**
 * Teleprompter scroll tick: `25 06 00 <seq> 04 <value>`; the original sends it to the right stem
 * roughly every two seconds with an incrementing position.
 */
class TeleprompterTickPacket(
    val seq: Int
) : OutgoingPacket(
    OutgoingPacketType.TELEPROMPTER_TICK,
    byteArrayOf(
        0x25.toByte(),
        0x06.toByte(),
        0x00.toByte(),
        (seq and 0xFF).toByte(),
        0x04.toByte(),
        (seq and 0xFF).toByte()
    )
)

private fun buildFrame(
    seq: Int,
    page: Int,
    lines: Int,
    flags: Int,
    text: String,
    command: Int = 0x01
): ByteArray {
    val body = text.toByteArray(Charsets.UTF_8)
    val total = 12 + body.size
    val frame = ByteArray(total)
    frame[0] = 0x09
    // The 0x09 frames carry a 16-bit little-endian length across bytes 1-2. Only the low byte used
    // to be written, so any frame over 255 bytes (a 7-line window of Thai text is ~700) announced
    // a truncated length and the firmware mis-read the payload. Short frames are byte-identical.
    frame[1] = (total and 0xFF).toByte()
    frame[2] = ((total ushr 8) and 0xFF).toByte()
    frame[3] = (seq and 0xFF).toByte()
    frame[4] = command.toByte()
    frame[5] = 0x02
    frame[6] = 0x00
    frame[7] = (page and 0xFF).toByte()
    frame[8] = 0x00
    frame[9] = (lines and 0xFF).toByte()
    frame[10] = ((flags ushr 8) and 0xFF).toByte()
    frame[11] = (flags and 0xFF).toByte()
    body.copyInto(frame, 12)
    return frame
}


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
    // 2C 66 <level> …: an unsigned byte, so 0x50 is 80% and not -48%. A truncated packet used to
    // throw inside the BLE notification callback.
    val level = if (bytes.size >= 3) bytes[2].toInt() and 0xFF else 0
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
    // Bounds-checked: a 1-2 byte notification used to throw IndexOutOfBoundsException here.
    val data = if (bytes.size > 2) bytes.copyOfRange(2, bytes.size) else ByteArray(0)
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

    /** Unsigned payload: a battery byte of 0xC8 is 200%, not -56%. */
    private val payloadUnsigned: Int = payload.toInt() and 0xFF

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
            0x0A.toByte() -> G1Event.GlassesSideBatteryLevel(payloadUnsigned)
            0x0B.toByte() -> G1Event.InCaseLidClosedCharging
            0x0E.toByte() -> G1Event.CaseCharging(payload == 0x01.toByte())
            0x0F.toByte() -> G1Event.CaseBatteryLevel(payloadUnsigned)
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

// =================================================================================================
// VERIFIED FW 1.6.6 NATIVE PROTOCOLS (TRANSLATE, TRANSCRIBE, EVEN AI)
// =================================================================================================

class ProtocolAckPacket(
    bytes: ByteArray,
    type: IncomingPacketType,
    responseTo: OutgoingPacketType
) : IncomingPacket(type, bytes, responseTo)

/** 0x39 Wake / Mode Sync: 39 05 00 <seq> 01 */
class WakeSyncPacket(seq: Int) : OutgoingPacket(
    OutgoingPacketType.WAKE_SYNC,
    byteArrayOf(0x39, 0x05, 0x00, (seq and 0xFF).toByte(), 0x01)
)

/** 0x50 Session Init (R stem only): 50 06 00 00 01 01 */
class SessionInitPacket : OutgoingPacket(
    OutgoingPacketType.SESSION_INIT,
    byteArrayOf(0x50, 0x06, 0x00, 0x00, 0x01, 0x01)
)

/** 0x1C Translate Language Config: 1c 00 <srcLang> <dstLang> (0x02=EN, 0x03=JP, 0x06=DE) */
class TranslateSetLangPacket(srcLang: Int = 0x02, dstLang: Int = 0x02) : OutgoingPacket(
    OutgoingPacketType.TRANSLATE_SET_LANG,
    byteArrayOf(0x1C, 0x00, (srcLang and 0xFF).toByte(), (dstLang and 0xFF).toByte())
)

/** 0x0F Translate Top/Original Pane: 0f <seq> <tot> <idx> 00 00 00 <utf8 with \r> */
class TranslateTopTextPacket(
    seq: Int,
    text: String,
    totalPkts: Int = 1,
    pktIdx: Int = 0
) : OutgoingPacket(
    OutgoingPacketType.TRANSLATE_TOP_TEXT,
    byteArrayOf(
        0x0F,
        (seq and 0xFF).toByte(),
        (totalPkts and 0xFF).toByte(),
        (pktIdx and 0xFF).toByte(),
        0x00, 0x00, 0x00
    ) + text.replace("\n", "\r").toByteArray(Charsets.UTF_8)
)

/** 0x0D Translate Bottom/Translated Pane: 0d <seq> <tot> <idx> <flag=02|00> 00 00 <utf8 with \r> */
class TranslateBottomTextPacket(
    seq: Int,
    text: String,
    isClear: Boolean = false,
    totalPkts: Int = 1,
    pktIdx: Int = 0
) : OutgoingPacket(
    OutgoingPacketType.TRANSLATE_BOTTOM_TEXT,
    byteArrayOf(
        0x0D,
        (seq and 0xFF).toByte(),
        (totalPkts and 0xFF).toByte(),
        (pktIdx and 0xFF).toByte(),
        if (isClear) 0x00 else 0x02,
        0x00, 0x00
    ) + text.replace("\n", "\r").toByteArray(Charsets.UTF_8)
)

/** 0x52 sub=0x01 Transcribe Control: state 0x01=Start, 0x03=Pause, 0x00=End */
class TranscribeControlPacket(seq: Int, state: Int) : OutgoingPacket(
    OutgoingPacketType.TRANSCRIBE_CTRL,
    byteArrayOf(0x52, 0x06, 0x00, (seq and 0xFF).toByte(), 0x01, (state and 0xFF).toByte())
)

/** 0x52 sub=0x02 Transcribe Streaming Text */
class TranscribeTextPacket(
    seq: Int,
    text: String,
    totalParts: Int = 2,
    currentPart: Int = 1,
    isFirstFrame: Boolean = false
) : OutgoingPacket(
    OutgoingPacketType.TRANSCRIBE_TEXT,
    run {
        val payload = text.toByteArray(Charsets.UTF_8)
        val totalLen = 12 + payload.size
        byteArrayOf(
            0x52,
            (totalLen and 0xFF).toByte(),
            ((totalLen ushr 8) and 0xFF).toByte(),
            (seq and 0xFF).toByte(),
            0x02,
            (totalParts and 0xFF).toByte(),
            ((totalParts ushr 8) and 0xFF).toByte(),
            (currentPart and 0xFF).toByte(),
            ((currentPart ushr 8) and 0xFF).toByte(),
            if (isFirstFrame) 0x01 else 0x00,
            0x00,
            0x00
        ) + payload
    }
)

/** 0x53 Transcribe 5s Heartbeat: 53 06 00 <seq> 03 00 */
class TranscribeHeartbeatPacket(seq: Int) : OutgoingPacket(
    OutgoingPacketType.TRANSCRIBE_HEARTBEAT,
    byteArrayOf(0x53, 0x06, 0x00, (seq and 0xFF).toByte(), 0x03, 0x00)
)

/** 0x56 Even AI Prep: 56 06 00 00 08 00 */
class EvenAIPrepPacket : OutgoingPacket(
    OutgoingPacketType.AI_PREP,
    byteArrayOf(0x56, 0x06, 0x00, 0x00, 0x08, 0x00)
)

/** 0x54 sub=0x01 Even AI State: 0x03=Listening, 0x01=Thinking (8B), 0x00=Exit */
class EvenAIStatePacket(seq: Int, state: Int) : OutgoingPacket(
    OutgoingPacketType.AI_CTRL,
    if (state == 0x01) {
        byteArrayOf(0x54, 0x08, 0x00, (seq and 0xFF).toByte(), 0x01, 0x01, 0x00, 0x00)
    } else {
        byteArrayOf(0x54, 0x06, 0x00, (seq and 0xFF).toByte(), 0x01, (state and 0xFF).toByte())
    }
)

/** 0x54 sub=0x02 Even AI Display Init: 54 0c 00 <seq> 02 01 00 01 00 01 00 00 */
class EvenAIDisplayInitPacket(seq: Int) : OutgoingPacket(
    OutgoingPacketType.AI_CTRL,
    byteArrayOf(0x54, 0x0C, 0x00, (seq and 0xFF).toByte(), 0x02, 0x01, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00)
)

/** 0x54 sub=0x03 Even AI Streaming Text */
class EvenAIStreamTextPacket(
    seq: Int,
    text: String,
    totalChunks: Int = 1,
    currentChunk: Int = 1
) : OutgoingPacket(
    OutgoingPacketType.AI_STREAM_TEXT,
    run {
        val payload = text.toByteArray(Charsets.UTF_8)
        val totalLen = 12 + payload.size
        byteArrayOf(
            0x54,
            (totalLen and 0xFF).toByte(),
            ((totalLen ushr 8) and 0xFF).toByte(),
            (seq and 0xFF).toByte(),
            0x03,
            (totalChunks and 0xFF).toByte(),
            ((totalChunks ushr 8) and 0xFF).toByte(),
            (currentChunk and 0xFF).toByte(),
            ((currentChunk ushr 8) and 0xFF).toByte(),
            0x00, 0x00,
            0xFF.toByte()
        ) + payload
    }
)

/** 0x55 Even AI 5s Heartbeat: 55 06 00 <hbSeq> 05 <hbSeq> */
class EvenAIHeartbeatPacket(hbSeq: Int) : OutgoingPacket(
    OutgoingPacketType.AI_HEARTBEAT,
    byteArrayOf(0x55, 0x06, 0x00, (hbSeq and 0xFF).toByte(), 0x05, (hbSeq and 0xFF).toByte())
)

/** 0x0E Mic Control (R stem only): 0e 01 = ON, 0e 00 = OFF */
class MicControlPacket(enabled: Boolean) : OutgoingPacket(
    OutgoingPacketType.MIC_CONTROL,
    byteArrayOf(0x0E, if (enabled) 0x01 else 0x00)
)

// =================================================================================================
// VERIFIED FW 1.6.6 NATIVE NAVIGATE PROTOCOL (0x0A)
// =================================================================================================

enum class G1TurnIcon(val code: Byte) {
    STRAIGHT(0x01),
    SLIGHT_RIGHT(0x02),
    TURN_RIGHT(0x03),
    SHARP_RIGHT(0x04),
    U_TURN(0x05),
    SHARP_LEFT(0x06),
    TURN_LEFT(0x07),
    SLIGHT_LEFT(0x08),
    ROUNDABOUT(0x09),
    ARRIVE(0x0A)
}

enum class G1DistanceUnit(val code: Int) {
    METERS(0x0001),
    KILOMETERS(0x0002),
    FEET(0x0003),
    MILES(0x0004)
}

/** 0x0A sub=0x00 Start Navigate: 0a 06 00 <seq> 00 01 */
class NavigateStartPacket(seq: Int) : OutgoingPacket(
    OutgoingPacketType.NAV_CTRL,
    byteArrayOf(0x0A, 0x06, 0x00, (seq and 0xFF).toByte(), 0x00, 0x01)
)

/**
 * 0x0A sub=0x01 Turn Info (verified 54B official FW 1.6.6 capture):
 * 0a <len_u16_LE> <seq> 01 <turnIcon> <dist_u16_LE> <unit_u16_LE>
 *   <duration>\0<totalDistance>\0<streetName>\0<nextTurnDistance>\0<arrivalTime>\0
 */
class NavigateTurnInfoPacket(
    seq: Int,
    turnIcon: G1TurnIcon,
    distanceValue: Int,
    distanceUnit: G1DistanceUnit,
    etaText: String,
    remainingText: String,
    streetName: String
) : OutgoingPacket(
    OutgoingPacketType.NAV_TURN,
    run {
        val unitShort = when (distanceUnit) {
            G1DistanceUnit.METERS -> "m"
            G1DistanceUnit.KILOMETERS -> "km"
            G1DistanceUnit.FEET -> "ft"
            G1DistanceUnit.MILES -> "mi"
        }
        val nextTurnDistText = if (distanceValue > 0) "$distanceValue$unitShort" else ""
        val strippedEta = etaText.replace(Regex("^Arrive\\s+", RegexOption.IGNORE_CASE), "").trim()
        val isClockTime = Regex("^\\d{1,2}:\\d{2}(\\s*[APMapm]{2})?$").matches(strippedEta)
        // Never duplicate the time across both field 1 (duration) and field 5 (arrivalTime):
        val cleanDuration = if (isClockTime) "" else strippedEta
        val cleanArrival = if (isClockTime) strippedEta else ""
        val cleanRemaining = remainingText.trim()
        val cleanStreet = streetName.ifBlank { "Continue" }
        val textPayload = "$cleanDuration\u0000$cleanRemaining\u0000$cleanStreet\u0000$nextTurnDistText\u0000$cleanArrival\u0000"
            .toByteArray(Charsets.UTF_8)
        val totalLen = 10 + textPayload.size
        val clampedDist = distanceValue.coerceIn(1, 0xFFFF)
        byteArrayOf(
            0x0A,
            (totalLen and 0xFF).toByte(),
            ((totalLen ushr 8) and 0xFF).toByte(),
            (seq and 0xFF).toByte(),
            0x01,
            turnIcon.code,
            (clampedDist and 0xFF).toByte(),
            ((clampedDist ushr 8) and 0xFF).toByte(),
            0x0A,
            0x00
        ) + textPayload
    }
)

/** 0x0A sub=0x02 Mini-Map Chunk: 0a <len_u16_LE> <seq> 02 <total_u16_LE> <idx_u16_LE> <data> */
class NavigateMiniMapChunkPacket(
    seq: Int,
    totalChunks: Int,
    chunkIndex: Int,
    data: ByteArray
) : OutgoingPacket(
    OutgoingPacketType.NAV_MAP,
    run {
        val totalLen = 9 + data.size
        byteArrayOf(
            0x0A,
            (totalLen and 0xFF).toByte(),
            ((totalLen ushr 8) and 0xFF).toByte(),
            (seq and 0xFF).toByte(),
            0x02,
            (totalChunks and 0xFF).toByte(),
            ((totalChunks ushr 8) and 0xFF).toByte(),
            (chunkIndex and 0xFF).toByte(),
            ((chunkIndex ushr 8) and 0xFF).toByte()
        ) + data
    }
)

/** 0x0A sub=0x03 Overview Map Chunk: 0a <len_u16_LE> <seq> 03 <total_u16_LE> <idx_u16_LE> 00 <data> */
class NavigateOverviewChunkPacket(
    seq: Int,
    totalChunks: Int,
    chunkIndex: Int,
    data: ByteArray
) : OutgoingPacket(
    OutgoingPacketType.NAV_MAP,
    run {
        val totalLen = 10 + data.size
        byteArrayOf(
            0x0A,
            (totalLen and 0xFF).toByte(),
            ((totalLen ushr 8) and 0xFF).toByte(),
            (seq and 0xFF).toByte(),
            0x03,
            (totalChunks and 0xFF).toByte(),
            ((totalChunks ushr 8) and 0xFF).toByte(),
            (chunkIndex and 0xFF).toByte(),
            ((chunkIndex ushr 8) and 0xFF).toByte(),
            0x00
        ) + data
    }
)

/** 0x0A sub=0x04 Navigate 1s Heartbeat (Right stem only): 0a 06 00 <seq> 04 <hbSeq> */
class NavigateHeartbeatPacket(seq: Int, hbSeq: Int) : OutgoingPacket(
    OutgoingPacketType.NAV_HEARTBEAT,
    byteArrayOf(0x0A, 0x06, 0x00, (seq and 0xFF).toByte(), 0x04, (hbSeq and 0xFF).toByte())
)

/** 0x0A sub=0x05 Exit Navigate: 0a 06 00 <seq> 05 01 */
class NavigateExitPacket(seq: Int) : OutgoingPacket(
    OutgoingPacketType.NAV_CTRL,
    byteArrayOf(0x0A, 0x06, 0x00, (seq and 0xFF).toByte(), 0x05, 0x01)
)

/**
 * Dashboard / notification settings blob for the lens: `04 01 00` followed by the JSON the shipped
 * app sends (key names recovered from the APK and the captured frame prefix).
 */
class DashboardSettingsPacket(json: String) : OutgoingPacket(
    OutgoingPacketType.DASHBOARD_SETTINGS,
    byteArrayOf(0x04, 0x01, 0x00) + json.toByteArray(Charsets.UTF_8)
)

/** `06 16 00 <seq> 01 …` dashboard clock & weather sync frame; see [DashboardTimeWeatherFrame]. */
class DashboardTimeWeatherPacket(bytes: ByteArray) : OutgoingPacket(
    OutgoingPacketType.DASHBOARD_TIME_WEATHER,
    bytes
)


/** Dashboard layout (display mode) frame for the lens (`06 …`), built by [DashboardLayoutFrame]. */
class DashboardLayoutPacket(bytes: ByteArray) : OutgoingPacket(
    OutgoingPacketType.DASHBOARD_LAYOUT,
    bytes
)

/** `22 05 00 <seq> 01` display nudge the lens needs after a dashboard layout change. */
class DashboardNudgePacket(bytes: ByteArray) : OutgoingPacket(
    OutgoingPacketType.DASHBOARD_NUDGE,
    bytes
)

/** `06 0c … <slot> 01` dashboard content frame; see [DashboardContentFrame]. */
class DashboardContentPacket(bytes: ByteArray) : OutgoingPacket(
    OutgoingPacketType.DASHBOARD_CONTENT,
    bytes
)

/** `1e …` dashboard Quick Note text frame; see [DashboardQuickNoteFrame]. */
class DashboardQuickNotePacket(bytes: ByteArray) : OutgoingPacket(
    OutgoingPacketType.DASHBOARD_QUICK_NOTE,
    bytes
)

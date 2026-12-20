package com.jstar.g1companion.dashboard

/**
 * Even Realities G1 Dashboard Time & Weather sync frame (`0x06`, subcommand `0x01`).
 *
 * Verified byte-for-byte against a live FW `1.6.6` capture (`docs/archive/MIGRATION_STATE.md:810`):
 * ```
 * 06 16 00 38 01 | 1d af 1d 6b | f4 09 f4 6b a2 01 00 00 | 02 | 0a | 00 | 00 | 02
 * ```
 * - `[0]`     : `0x06` Dashboard command
 * - `[1..2]`  : `0x0016` (22 bytes total, uint16 LE)
 * - `[3]`     : `seq` (uint8)
 * - `[4]`     : `0x01` Set Time & Weather subcommand
 * - `[5..8]`  : `epochSec` (uint32 LE)
 * - `[9..16]` : `epochMs` (uint64 LE)
 * - `[17]`    : `weatherIconId` (`0x00`..`0x10`)
 * - `[18]`    : `tempC` (signed int8 in Celsius)
 * - `[19]`    : `tempUnit` (`0x00` = °C, `0x01` = °F)
 * - `[20]`    : `timeFormat` (`0x00` = 24H, `0x01` = 12H)
 * - `[21]`    : `0x02` (FW 1.6.6 trailing byte, matching `DashboardLayoutFrame`)
 */
object DashboardTimeWeatherFrame {

    const val FRAME_LENGTH = 22
    const val SUBCMD_TIME_WEATHER: Byte = 0x01
    const val TRAILING_FW166: Byte = 0x02

    object WeatherIcon {
        const val NONE: Byte = 0x00
        const val NIGHT: Byte = 0x01
        const val CLOUDS: Byte = 0x02
        const val DRIZZLE: Byte = 0x03
        const val HEAVY_DRIZZLE: Byte = 0x04
        const val RAIN: Byte = 0x05
        const val HEAVY_RAIN: Byte = 0x06
        const val THUNDER: Byte = 0x07
        const val THUNDERSTORM: Byte = 0x08
        const val SNOW: Byte = 0x09
        const val MIST: Byte = 0x0A
        const val FOG: Byte = 0x0B
        const val SAND: Byte = 0x0C
        const val SQUALLS: Byte = 0x0D
        const val TORNADO: Byte = 0x0E
        const val FREEZING: Byte = 0x0F
        const val SUNNY: Byte = 0x10
    }

    /**
     * Maps Open-Meteo WMO weather interpretation codes to Even G1 native dashboard icon IDs.
     */
    fun wmoToIconId(wmoCode: Int, isDay: Boolean = true): Byte = when (wmoCode) {
        0, 1 -> if (isDay) WeatherIcon.SUNNY else WeatherIcon.NIGHT
        2, 3 -> WeatherIcon.CLOUDS
        45 -> WeatherIcon.FOG
        48 -> WeatherIcon.MIST
        51, 53 -> WeatherIcon.DRIZZLE
        55 -> WeatherIcon.HEAVY_DRIZZLE
        56, 57, 66, 67 -> WeatherIcon.FREEZING
        61, 63, 80, 81 -> WeatherIcon.RAIN
        65, 82 -> WeatherIcon.HEAVY_RAIN
        71, 73, 75, 77, 85, 86 -> WeatherIcon.SNOW
        95 -> WeatherIcon.THUNDER
        96, 99 -> WeatherIcon.THUNDERSTORM
        else -> WeatherIcon.CLOUDS
    }

    /**
     * Converts a UTC epoch timestamp to the local wall-clock epoch (shifting by [timeZone]'s
     * offset including DST). G1's `0x06 0x01` payload carries no separate timezone field, so
     * shifting by the local offset ensures the lens renders local time in non-UTC zones while
     * remaining identical to UTC in UTC+0.
     */
    fun localEpochMs(
        utcMs: Long = System.currentTimeMillis(),
        timeZone: java.util.TimeZone = java.util.TimeZone.getDefault()
    ): Long = utcMs + timeZone.getOffset(utcMs)

    /**
     * Builds the 22-byte FW `1.6.6` `0x06 0x16` Time & Weather frame.
     *
     * @param epochMs Wall-clock epoch milliseconds to encode. Pass `System.currentTimeMillis() + tzOffsetMs`
     *   if hardware testing (H2) confirms the glasses display shifted local epoch rather than UTC.
     * @param weatherIconId G1 native weather icon (`0x00`..`0x10`). Pass [WeatherIcon.NONE] when
     *   weather has not been fetched yet.
     * @param tempC Temperature in Celsius (clamped to signed byte `-128..127`).
     * @param useFahrenheit `false` = Celsius (`0x00`), `true` = Fahrenheit (`0x01`).
     * @param use12HourClock `false` = 24-hour (`0x00`), `true` = 12-hour (`0x01`).
     */
    fun build(
        seq: Int,
        epochMs: Long,
        weatherIconId: Byte = WeatherIcon.NONE,
        tempC: Int = 0,
        useFahrenheit: Boolean = false,
        use12HourClock: Boolean = false,
        trailingByte: Byte = TRAILING_FW166
    ): ByteArray {
        val epochSec = epochMs / 1_000L
        val out = ByteArray(FRAME_LENGTH)
        out[0] = 0x06
        out[1] = (FRAME_LENGTH and 0xFF).toByte()
        out[2] = ((FRAME_LENGTH ushr 8) and 0xFF).toByte()
        out[3] = (seq and 0xFF).toByte()
        out[4] = SUBCMD_TIME_WEATHER

        // Bytes 5..8: 32-bit epoch seconds (little-endian)
        out[5] = (epochSec and 0xFFL).toByte()
        out[6] = ((epochSec ushr 8) and 0xFFL).toByte()
        out[7] = ((epochSec ushr 16) and 0xFFL).toByte()
        out[8] = ((epochSec ushr 24) and 0xFFL).toByte()

        // Bytes 9..16: 64-bit epoch milliseconds (little-endian)
        for (i in 0 until 8) {
            out[9 + i] = ((epochMs ushr (i * 8)) and 0xFFL).toByte()
        }

        out[17] = weatherIconId
        out[18] = tempC.coerceIn(-128, 127).toByte()
        out[19] = if (useFahrenheit) 0x01 else 0x00
        out[20] = if (use12HourClock) 0x01 else 0x00
        out[21] = trailingByte
        return out
    }
}

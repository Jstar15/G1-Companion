package com.jstar.g1companion.dashboard

import com.jstar.g1companion.core.IncomingPacketType
import com.jstar.g1companion.core.OutgoingPacketType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the 22-byte FW 1.6.6 Time & Weather frame (`0x06`, subcommand `0x01`) against the exact
 * live capture recorded in `docs/archive/MIGRATION_STATE.md:810`:
 *
 * `06 16 00 38 01 1d af 1d 6b f4 09 f4 6b a2 01 00 00 02 0a 00 00 02`
 */
class DashboardTimeWeatherFrameTest {

    @Test
    fun buildMatchesCapturedFw166FrameByteForByte() {
        val frame = DashboardTimeWeatherFrame.build(
            seq = 0x38,
            epochMs = 1_797_107_485_172L,
            weatherIconId = DashboardTimeWeatherFrame.WeatherIcon.CLOUDS,
            tempC = 10,
            useFahrenheit = false,
            use12HourClock = false
        )
        val expected = byteArrayOf(
            0x06, 0x16, 0x00, 0x38, 0x01,
            0x1d, 0xaf.toByte(), 0x1d, 0x6b,
            0xf4.toByte(), 0x09, 0xf4.toByte(), 0x6b, 0xa2.toByte(), 0x01, 0x00, 0x00,
            0x02, 0x0a, 0x00, 0x00, 0x02
        )
        assertArrayEquals(expected, frame)
    }

    @Test
    fun buildEncodesFahrenheit12HourAndNegativeTemperature() {
        val frame = DashboardTimeWeatherFrame.build(
            seq = 0x05,
            epochMs = 1_700_000_000_500L,
            weatherIconId = DashboardTimeWeatherFrame.WeatherIcon.SNOW,
            tempC = -5,
            useFahrenheit = true,
            use12HourClock = true
        )
        assertEquals(22, frame.size)
        assertEquals(DashboardTimeWeatherFrame.WeatherIcon.SNOW, frame[17])
        assertEquals((-5).toByte(), frame[18])
        assertEquals(0x01.toByte(), frame[19])
        assertEquals(0x01.toByte(), frame[20])
        assertEquals(0x02.toByte(), frame[21])
    }

    @Test
    fun wmoCodeMapsDayNightAndSevereConditions() {
        assertEquals(DashboardTimeWeatherFrame.WeatherIcon.SUNNY, DashboardTimeWeatherFrame.wmoToIconId(0, isDay = true))
        assertEquals(DashboardTimeWeatherFrame.WeatherIcon.NIGHT, DashboardTimeWeatherFrame.wmoToIconId(0, isDay = false))
        assertEquals(DashboardTimeWeatherFrame.WeatherIcon.CLOUDS, DashboardTimeWeatherFrame.wmoToIconId(2))
        assertEquals(DashboardTimeWeatherFrame.WeatherIcon.RAIN, DashboardTimeWeatherFrame.wmoToIconId(61))
        assertEquals(DashboardTimeWeatherFrame.WeatherIcon.THUNDERSTORM, DashboardTimeWeatherFrame.wmoToIconId(99))
    }

    @Test
    fun localEpochShiftsByTimezoneOffsetAndPreservesUtcInZeroZone() {
        val utcMs = 1_797_107_485_172L
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val bangkok = java.util.TimeZone.getTimeZone("GMT+07:00")
        assertEquals(utcMs, DashboardTimeWeatherFrame.localEpochMs(utcMs, utc))
        assertEquals(utcMs + 7 * 3_600_000L, DashboardTimeWeatherFrame.localEpochMs(utcMs, bangkok))
    }

    @Test
    fun dashboardAckRoutesBySubcommand() {
        val timeAck = IncomingPacketType.DASHBOARD_RESPONSE.factory(
            byteArrayOf(0x06, 0x06, 0x00, 0x38, 0x01, 0xC9.toByte())
        )
        val layoutAck = IncomingPacketType.DASHBOARD_RESPONSE.factory(
            byteArrayOf(0x06, 0x06, 0x00, 0x30, 0x06, 0xC9.toByte())
        )
        val contentAck = IncomingPacketType.DASHBOARD_RESPONSE.factory(
            byteArrayOf(0x06, 0x06, 0x00, 0x31, 0x03, 0xC9.toByte())
        )
        assertEquals(OutgoingPacketType.DASHBOARD_TIME_WEATHER, timeAck?.responseTo)
        assertEquals(OutgoingPacketType.DASHBOARD_LAYOUT, layoutAck?.responseTo)
        assertEquals(OutgoingPacketType.DASHBOARD_CONTENT, contentAck?.responseTo)
    }
}

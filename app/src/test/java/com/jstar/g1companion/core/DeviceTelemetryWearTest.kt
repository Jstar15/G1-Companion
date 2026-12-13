package com.jstar.g1companion.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Wear / lid / charging folding.
 *
 * These labels are the only thing the user sees about the case, so a stale lid flag or a lone
 * charging flag must not turn into "Unknown".
 */
class DeviceTelemetryWearTest {

    @Test
    fun `being worn clears a stale lid-open flag`() {
        val telemetry = DeviceTelemetry()
            .reduce(G1Event.InCaseLidOpen)
            .reduce(G1Event.Worn)
        assertEquals(true, telemetry.worn)
        assertNull(telemetry.lidOpen)
        assertEquals("Wearing", telemetry.wearLabel())
    }

    @Test
    fun `lid closed without charging reads as lid closed`() {
        val telemetry = DeviceTelemetry()
            .reduce(G1Event.InCaseLidClosedCharging)
            .reduce(G1Event.CaseCharging(false))
        assertEquals("In case (lid closed)", telemetry.wearLabel())
    }

    @Test
    fun `a single charging flag is enough to report charging`() {
        assertEquals("Charging", DeviceTelemetry(glassesCharging = true).chargingLabel())
        assertEquals("Charging", DeviceTelemetry(caseCharging = true).chargingLabel())
    }

    @Test
    fun `a single not-charging flag is enough to report not charging`() {
        assertEquals("Not charging", DeviceTelemetry(caseCharging = false).chargingLabel())
        assertEquals("Not charging", DeviceTelemetry(glassesCharging = false).chargingLabel())
    }

    @Test
    fun `no charging information still reads as unknown`() {
        assertEquals("Unknown", DeviceTelemetry().chargingLabel())
    }

    @Test
    fun `glasses battery events clamp and fold`() {
        val telemetry = DeviceTelemetry()
            .reduce(G1Event.GlassesSideBatteryLevel(200))
            .reduce(G1Event.GlassesSideCharging(true))
        assertEquals(100, telemetry.glassesBatteryPercent)
        assertEquals(true, telemetry.glassesCharging)
    }
}

package com.jstar.g1companion.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** Folding of G1 events into the telemetry snapshot shown in the UI. */
class DeviceTelemetryTest {

    @Test
    fun `case battery and charging events update state`() {
        val telemetry = DeviceTelemetry()
            .reduce(G1Event.CaseBatteryLevel(82))
            .reduce(G1Event.CaseCharging(true))
        assertEquals(82, telemetry.caseBatteryPercent)
        assertEquals(true, telemetry.caseCharging)
        assertEquals("Charging", telemetry.chargingLabel())
    }

    @Test
    fun `battery levels are clamped to a percentage`() {
        assertEquals(100, DeviceTelemetry().reduce(G1Event.CaseBatteryLevel(140)).caseBatteryPercent)
        assertEquals(0, DeviceTelemetry().reduce(G1Event.CaseBatteryLevel(-3)).caseBatteryPercent)
    }

    @Test
    fun `wear and lid events describe the wear state`() {
        assertEquals("Wearing", DeviceTelemetry().reduce(G1Event.Worn).wearLabel())
        val openCase = DeviceTelemetry().reduce(G1Event.Worn).reduce(G1Event.InCaseLidOpen)
        assertEquals("In case (lid open)", openCase.wearLabel())
        val closedCase = DeviceTelemetry().reduce(G1Event.InCaseLidClosedCharging)
        assertEquals("In case (charging)", closedCase.wearLabel())
    }

    @Test
    fun `unrelated events leave the snapshot untouched`() {
        val before = DeviceTelemetry(caseBatteryPercent = 50)
        assertEquals(before, before.reduce(G1Event.TouchpadDoubleTap))
    }

    @Test
    fun `unknown charging state is reported honestly`() {
        assertEquals("Unknown", DeviceTelemetry().chargingLabel())
    }
}

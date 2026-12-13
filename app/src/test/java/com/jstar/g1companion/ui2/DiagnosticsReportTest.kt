package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.data.DiagnosticsReport

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stage 3 / S3.2: the diagnostics export is what beta users paste into a bug report, so it must be
 * impossible for it to carry an API key or anything the user said.
 */
class DiagnosticsReportTest {

    private fun input(vararg lines: String) = DiagnosticsReport.Input(
        appVersion = "2.3.0",
        versionCode = 230L,
        buildType = "release",
        androidRelease = "15",
        androidSdk = 35,
        deviceModel = "Pixel 7",
        g1Connected = true,
        g1Name = "G1 Left",
        g1Firmware = "1.6.6",
        batteryPercent = 77,
        micSource = "Phone",
        eventLines = lines.toList()
    )

    @Test
    fun `includes the allowed device and connection fields`() {
        val report = DiagnosticsReport.build(input("TouchpadSingleTap"))
        assertTrue(report.contains("2.3.0 (230)"))
        assertTrue(report.contains("Pixel 7"))
        assertTrue(report.contains("API 35"))
        assertTrue(report.contains("connected: yes"))
        assertTrue(report.contains("1.6.6"))
        assertTrue(report.contains("77%"))
        assertTrue(report.contains("TouchpadSingleTap"))
    }

    @Test
    fun `never includes an api key`() {
        val report = DiagnosticsReport.build(
            input(
                "request Authorization: Bearer sk-proj-abcdef123456",
                "api_key=sk-live-987654321",
                "POST /v1/audio -> 200"
            )
        )
        assertFalse("the key must be gone", report.contains("sk-proj-abcdef123456"))
        assertFalse("the key must be gone", report.contains("sk-live-987654321"))
        assertFalse(report.contains("Bearer sk-"))
        assertTrue("non-secret lines survive", report.contains("POST /v1/audio -> 200"))
        assertTrue(report.contains(DiagnosticsReport.REDACTED))
    }

    @Test
    fun `never includes a transcript`() {
        val report = DiagnosticsReport.build(
            input(
                "Person A final: hello there",
                "partial transcript updated",
                "Translate: à¸ªà¸§à¸±à¸ªà¸”à¸µà¸„à¸£à¸±à¸š",
                "G1 connected"
            )
        )
        assertFalse(report.contains("hello there"))
        assertFalse(report.contains("à¸ªà¸§à¸±à¸ªà¸”à¸µà¸„à¸£à¸±à¸š"))
        assertFalse(report.contains("transcript updated"))
        assertTrue(report.contains("G1 connected"))
    }

    @Test
    fun `redacts any non-latin text even without a transcript marker`() {
        val report = DiagnosticsReport.build(input("Notification text: à¸£à¸²à¸„à¸²à¹€à¸—à¹ˆà¸²à¹„à¸«à¸£à¹ˆ", "Battery 88%"))
        assertFalse(report.contains("à¸£à¸²à¸„à¸²à¹€à¸—à¹ˆà¸²à¹„à¸«à¸£à¹ˆ"))
        assertTrue(report.contains("Battery 88%"))
    }

    @Test
    fun `caps the number of event lines`() {
        val lines = (1..400).map { "event-$it" }
        val report = DiagnosticsReport.build(input(*lines.toTypedArray()))
        assertFalse("old lines are dropped", report.contains("event-1\n"))
        assertTrue("the newest lines are kept", report.contains("event-400"))
        val included = lines.count { report.contains("$it\n") || report.contains("$it\r") }
        assertTrue("at most $MAX lines, got $included", included <= DiagnosticsReport.MAX_EVENT_LINES)
    }

    @Test
    fun `truncates an enormous line`() {
        val long = "x".repeat(5_000)
        val report = DiagnosticsReport.build(input(long))
        assertFalse("the full line must not be dumped", report.contains(long))
        val truncated = report.lines().firstOrNull { it.startsWith("xxx") }
        assertTrue("the long line must be present", truncated != null)
        assertTrue(
            "expected ${DiagnosticsReport.MAX_LINE_CHARS}+1 chars, was ${truncated!!.length}",
            truncated.length == DiagnosticsReport.MAX_LINE_CHARS + 1
        )
        assertTrue("the truncation marker must be visible", truncated.endsWith("\u2026"))
    }

    @Test
    fun `handles an empty event log`() {
        val report = DiagnosticsReport.build(input())
        assertTrue(report.contains("(none)"))
        assertFalse(report.contains("api_key"))
    }

    @Test
    fun `the trailing disclaimer is always present`() {
        val report = DiagnosticsReport.build(input("anything"))
        assertTrue(report.contains("No API keys and no transcripts are included"))
    }

    private companion object {
        val MAX = DiagnosticsReport.MAX_EVENT_LINES
    }
}

package com.jstar.g1companion.ui2.data

/**
 * Builds the sanitized "Export Diagnostics" text shown in Developer Mode.
 *
 * Everything here is an **allowlist**: the report only renders the fields passed in, and every event
 * line is scrubbed before it is included. That is deliberate — a bug report must never carry the
 * user's OpenAI key or anything they said.
 *
 * Pure Kotlin so the redaction rules are unit-testable.
 */
object DiagnosticsReport {

    /** Cap on included event lines, so the shared text stays readable in a chat or mail client. */
    const val MAX_EVENT_LINES = 150

    /** Longest single event line kept; BLE dumps can be enormous. */
    const val MAX_LINE_CHARS = 300

    const val REDACTED = "[redacted]"

    data class Input(
        val appVersion: String,
        val versionCode: Long,
        val buildType: String,
        val androidRelease: String,
        val androidSdk: Int,
        val deviceModel: String,
        val g1Connected: Boolean,
        val g1Name: String? = null,
        val g1Firmware: String? = null,
        val batteryPercent: Int? = null,
        val micSource: String? = null,
        val eventLines: List<String> = emptyList()
    )

    fun build(input: Input): String = buildString {
        appendLine("G1 Companion diagnostics")
        appendLine("=======================")
        appendLine("Generated: ${input.buildType} build")
        appendLine()
        appendLine("App")
        appendLine("- version: ${input.appVersion} (${input.versionCode})")
        appendLine("- build: ${input.buildType}")
        appendLine()
        appendLine("Device")
        appendLine("- model: ${input.deviceModel}")
        appendLine("- android: ${input.androidRelease} (API ${input.androidSdk})")
        appendLine()
        appendLine("Glasses")
        appendLine("- connected: ${if (input.g1Connected) "yes" else "no"}")
        appendLine("- name: ${input.g1Name ?: "-"}")
        appendLine("- firmware: ${input.g1Firmware ?: "-"}")
        appendLine("- battery: ${input.batteryPercent?.let { "$it%" } ?: "-"}")
        appendLine("- mic source: ${input.micSource ?: "-"}")
        appendLine()
        appendLine("Recent events (sanitized, last ${MAX_EVENT_LINES})")
        appendLine("--------------------------------------------------")
        if (input.eventLines.isEmpty()) {
            appendLine("(none)")
        } else {
            input.eventLines.takeLast(MAX_EVENT_LINES).forEach { line ->
                appendLine(sanitizeLine(line))
            }
        }
        appendLine("--------------------------------------------------")
        appendLine("No API keys and no transcripts are included in this report.")
    }

    /**
     * Scrubs one event line.
     *
     * Dropped entirely:
     * - anything that looks like a credential (`sk-…`, `api_key`, `Authorization`, `Bearer`, `token=`)
     * - transcript-bearing lines ("transcript", "partial", "final:") — the recognisers log the text
     * - any line containing Thai/CJK/Arabic script, i.e. non-ASCII letters, because a user's speech is
     *   the only reason such text ends up in a BLE event log
     */
    fun sanitizeLine(raw: String): String {
        val trimmed = raw.trim().replace('\n', ' ').replace('\r', ' ')
        if (trimmed.isEmpty()) return ""

        val lower = trimmed.lowercase()
        if (SECRET_MARKERS.any { lower.contains(it) }) return "$REDACTED (credential-like event)"
        if (TRANSCRIPT_MARKERS.any { lower.contains(it) }) return "$REDACTED (transcript-like event)"
        if (containsNonAsciiLetters(trimmed)) return "$REDACTED (non-latin text event)"

        return if (trimmed.length > MAX_LINE_CHARS) trimmed.take(MAX_LINE_CHARS) + "…" else trimmed
    }

    private val SECRET_MARKERS = listOf(
        "sk-",
        "sk_",
        "api_key",
        "api-key",
        "apikey",
        "authorization",
        "bearer ",
        "token=",
        "password",
        "secret"
    )

    private val TRANSCRIPT_MARKERS = listOf(
        "transcript",
        "partial",
        "final:",
        "recognized",
        "translated"
    )

    /** True when the line carries letters outside ASCII (Thai, CJK, Arabic, Cyrillic, …). */
    private fun containsNonAsciiLetters(text: String): Boolean =
        text.any { it.code > 0x7F && it.isLetter() }
}

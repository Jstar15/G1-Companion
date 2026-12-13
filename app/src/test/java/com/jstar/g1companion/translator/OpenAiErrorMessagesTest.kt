package com.jstar.g1companion.translator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The live Translate screen now surfaces engine errors, so the wording has to say what to do. The
 * motivating case: HTTP 429 with an empty OpenAI balance, which used to produce no message at all.
 */
class OpenAiErrorMessagesTest {

    @Test
    fun `exhausted credits are called out, not reported as a rate limit`() {
        val body = """{"error":{"message":"You have no credits remaining.","type":"insufficient_quota","code":"credit_balance_exhausted"}}"""
        val message = OpenAiErrorMessages.forStatus(429, body)
        assertTrue(message.contains("no credits left"))
        assertTrue(message.contains(OpenAiErrorMessages.BILLING_URL))
        assertTrue(message.contains("Local ONNX"))
        assertFalse(message.contains("rate limit hit"))
    }

    @Test
    fun `a plain 429 stays a rate limit`() {
        val message = OpenAiErrorMessages.forStatus(429, """{"error":{"type":"rate_limit_exceeded"}}""")
        assertTrue(message.contains("rate limit"))
        assertFalse(message.contains("no credits left"))
    }

    @Test
    fun `quota detection also catches the human readable variants`() {
        assertTrue(OpenAiErrorMessages.isQuotaExhausted("You exceeded your current quota, please check your plan"))
        assertTrue(OpenAiErrorMessages.isQuotaExhausted("... CREDIT_BALANCE_EXHAUSTED ..."))
        assertFalse(OpenAiErrorMessages.isQuotaExhausted("tokens per min limit reached"))
        assertFalse(OpenAiErrorMessages.isQuotaExhausted(null))
        assertFalse(OpenAiErrorMessages.isQuotaExhausted(""))
    }

    @Test
    fun `auth and model errors point at settings`() {
        assertTrue(OpenAiErrorMessages.forStatus(401).contains("Invalid OpenAI API key"))
        assertTrue(OpenAiErrorMessages.forStatus(403).contains("Invalid OpenAI API key"))
        assertTrue(OpenAiErrorMessages.forStatus(404).contains("Settings"))
    }

    @Test
    fun `outages suggest the offline engines`() {
        for (code in listOf(500, 502, 503, 504)) {
            val message = OpenAiErrorMessages.forStatus(code)
            assertTrue(message.contains("unavailable"))
            assertTrue(message.contains("Google Offline"))
        }
    }

    @Test
    fun `unknown statuses still mention the status code`() {
        assertEquals(
            "OpenAI translation failed (HTTP 418). Check your connection or API settings.",
            OpenAiErrorMessages.forStatus(418)
        )
    }
}

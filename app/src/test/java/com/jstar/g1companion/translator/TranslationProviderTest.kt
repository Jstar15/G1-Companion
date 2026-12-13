package com.jstar.g1companion.translator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DeepSeek support is a provider switch on the same chat-completions protocol, so routing and key
 * selection are the things that can silently break (e.g. sending the OpenAI key to DeepSeek).
 */
class TranslationProviderTest {

    @Test
    fun `deepseek models route to deepseek`() {
        assertEquals(TranslationProvider.DEEPSEEK, TranslationProvider.forModel("deepseek-chat"))
        assertEquals(TranslationProvider.DEEPSEEK, TranslationProvider.forModel("deepseek-reasoner"))
        assertEquals(TranslationProvider.DEEPSEEK, TranslationProvider.forModel("DeepSeek-Chat"))
        assertEquals(TranslationProvider.DEEPSEEK, TranslationProvider.forModel("  deepseek-chat "))
        assertTrue(TranslationProvider.isDeepSeekModel("deepseek-chat"))
    }

    @Test
    fun `everything else keeps using openai`() {
        for (model in listOf("gpt-4o-mini", "gpt-4.1-mini", "gpt-5-mini", "Local ONNX", "Google Offline (ML Kit)", null)) {
            assertEquals("model=$model", TranslationProvider.OPENAI, TranslationProvider.forModel(model))
            assertFalse(TranslationProvider.isDeepSeekModel(model))
        }
    }

    @Test
    fun `each provider has its own endpoint`() {
        assertEquals("https://api.openai.com/v1/chat/completions", TranslationProvider.OPENAI.endpoint)
        assertEquals("https://api.deepseek.com/v1/chat/completions", TranslationProvider.DEEPSEEK.endpoint)
    }

    @Test
    fun `missing key message names the provider that is missing`() {
        assertTrue(OpenAiErrorMessages.missingKey(TranslationProvider.DEEPSEEK).contains("DeepSeek API key"))
        assertTrue(OpenAiErrorMessages.missingKey().contains("OpenAI API key"))
        assertTrue(OpenAiErrorMessages.missingKey(TranslationProvider.DEEPSEEK).contains("Local ONNX"))
    }

    @Test
    fun `deepseek quota errors point at the deepseek top-up page`() {
        val message = OpenAiErrorMessages.forStatus(
            code = 402,
            body = """{"error":{"message":"Insufficient Balance","type":"unknown_error"}}""",
            provider = TranslationProvider.DEEPSEEK
        )
        assertTrue(message.contains("DeepSeek"))
        assertTrue(message.contains(OpenAiErrorMessages.DEEPSEEK_BILLING_URL))
        assertFalse(message.contains("platform.openai.com"))
    }

    @Test
    fun `openai quota errors still point at the openai billing page`() {
        val message = OpenAiErrorMessages.forStatus(
            code = 429,
            body = """{"error":{"type":"insufficient_quota","code":"credit_balance_exhausted"}}""",
            provider = TranslationProvider.OPENAI
        )
        assertTrue(message.contains("OpenAI"))
        assertTrue(message.contains(OpenAiErrorMessages.BILLING_URL))
        assertFalse(message.contains("platform.deepseek.com"))
    }

    @Test
    fun `insufficient balance bodies are recognised as quota`() {
        assertTrue(OpenAiErrorMessages.isQuotaExhausted("""{"error":{"message":"Insufficient Balance"}}"""))
        assertTrue(OpenAiErrorMessages.isQuotaExhausted("""{"code":"insufficient_balance"}"""))
    }

    @Test
    fun `provider name appears in generic failures`() {
        val message = OpenAiErrorMessages.forStatus(500, provider = TranslationProvider.DEEPSEEK)
        assertTrue(message.startsWith("DeepSeek is unavailable"))
        assertTrue(message.contains("Google Offline"))
    }
}

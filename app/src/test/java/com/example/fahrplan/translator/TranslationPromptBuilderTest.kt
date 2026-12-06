package com.example.fahrplan.translator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationPromptBuilderTest {

    @Test
    fun `resolveLanguageName maps ISO codes and preserves custom names`() {
        assertEquals("Thai", TranslationPromptBuilder.resolveLanguageName("th"))
        assertEquals("English", TranslationPromptBuilder.resolveLanguageName("en-US"))
        assertEquals("Japanese", TranslationPromptBuilder.resolveLanguageName("ja"))
        assertEquals("Spanish", TranslationPromptBuilder.resolveLanguageName("es"))
        assertEquals("Swahili", TranslationPromptBuilder.resolveLanguageName("Swahili"))
    }

    @Test
    fun `computeTimingTag distinguishes start, continuation, and speaker pause`() {
        assertEquals("[start]", TranslationPromptBuilder.computeTimingTag(0L, 10_000L))
        assertEquals("[cont]", TranslationPromptBuilder.computeTimingTag(10_000L, 12_400L))
        assertEquals("[pause 4.2s]", TranslationPromptBuilder.computeTimingTag(10_000L, 14_200L))
    }

    @Test
    fun `cross-language prompt handles Thai to English and arbitrary target languages cleanly`() {
        val thToEn = TranslationPromptBuilder.buildSystemPrompt("th", "en")
        assertTrue(thToEn.contains("Thai -> English"))
        assertTrue(thToEn.contains("conversational English"))
        assertTrue(thToEn.contains("tonal/phonetic errors"))
        assertTrue(thToEn.contains("[cont]"))
        assertTrue(thToEn.contains("[pause]"))
        assertTrue("Prompt should stay token-lean", thToEn.length < 900)

        val enToTh = TranslationPromptBuilder.buildSystemPrompt("en", "th")
        assertTrue(enToTh.contains("English -> Thai"))
        assertTrue(enToTh.contains("conversational Thai"))
        assertFalse(enToTh.contains("conversational English"))

        val jaToEs = TranslationPromptBuilder.buildSystemPrompt("ja", "es")
        assertTrue(jaToEs.contains("Japanese -> Spanish"))
        assertTrue(jaToEs.contains("conversational Spanish"))
    }

    @Test
    fun `same-language prompt switches to ASR cleanup mode`() {
        assertTrue(TranslationPromptBuilder.isSameLanguage("en", "en-US"))
        val enToEn = TranslationPromptBuilder.buildSystemPrompt("en", "en")
        assertTrue(enToEn.contains("Live ASR cleanup (English)"))
        assertTrue(enToEn.contains("[cont]"))
        assertTrue(enToEn.contains("NEVER finish or predict unspoken words"))
        assertTrue(enToEn.contains("high-probability phonetic/contextual mishearings"))
        assertTrue("Same-language prompt should stay token-lean", enToEn.length < 900)
    }

    @Test
    fun `buildRequestJson produces valid OpenAI chat completions payload with timing tags`() {
        val json = TranslationPromptBuilder.buildRequestJson(
            model = "gpt-4o-mini",
            sourceLang = "th",
            targetLang = "en",
            originalText = "ไปกินข้าวกันไหม",
            timingTag = "[cont]",
            contextHistory = listOf(ContextTurn("[start]", "หิวแล้ว", "I'm hungry already."))
        )

        assertEquals("gpt-4o-mini", json.getString("model"))
        assertEquals(0.2, json.getDouble("temperature"), 0.001)
        assertEquals(200, json.getInt("max_tokens"))
        assertEquals("json_object", json.getJSONObject("response_format").getString("type"))

        val messages = json.getJSONArray("messages")
        assertEquals(2, messages.length())
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertEquals("user", messages.getJSONObject(1).getString("role"))
        val userContent = messages.getJSONObject(1).getString("content")
        assertTrue(userContent.contains("[start] หิวแล้ว => I'm hungry already."))
        assertTrue(userContent.contains("Current ASR [cont]: ไปกินข้าวกันไหม"))
    }
}

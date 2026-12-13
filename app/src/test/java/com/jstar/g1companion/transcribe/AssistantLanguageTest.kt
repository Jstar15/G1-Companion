package com.jstar.g1companion.transcribe

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The assistant's spoken language drives the recogniser in DeepSeek chat mode, so a bad or missing
 * value must fall back to English rather than leaving the recogniser unconfigured.
 */
class AssistantLanguageTest {

    private val namesByCode = mapOf(
        "en" to "English",
        "th" to "Thai",
        "ja" to "Japanese"
    )

    @Test
    fun `defaults to english`() {
        assertEquals("en", AssistantLanguage.DEFAULT_CODE)
        assertEquals("English", AssistantLanguage.label(null, namesByCode))
        assertEquals("English", AssistantLanguage.label("", namesByCode))
    }

    @Test
    fun `resolves known codes ignoring case and whitespace`() {
        assertEquals("Thai", AssistantLanguage.label("th", namesByCode))
        assertEquals("Thai", AssistantLanguage.label(" TH ", namesByCode))
        assertEquals("Japanese", AssistantLanguage.label("ja", namesByCode))
    }

    @Test
    fun `unknown codes degrade to the upper-cased code instead of crashing`() {
        assertEquals("XX", AssistantLanguage.label("xx", namesByCode))
    }

    @Test
    fun `normalize keeps valid codes and repairs the rest`() {
        assertEquals("th", AssistantLanguage.normalize("TH"))
        // Stored codes are lower-case everywhere else in settings, so a regional code is folded too.
        assertEquals("zh_tw", AssistantLanguage.normalize("zh_TW"))
        assertEquals("en", AssistantLanguage.normalize(null))
        assertEquals("en", AssistantLanguage.normalize(""))
        assertEquals("en", AssistantLanguage.normalize("not-a-code"))
    }

    @Test
    fun `namesByCode inverts the settings catalogue`() {
        val inverted = AssistantLanguage.namesByCode(mapOf("English" to "en", "Thai" to "th"))
        assertEquals("English", inverted["en"])
        assertEquals("Thai", inverted["th"])
    }
}

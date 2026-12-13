package com.jstar.g1companion.translator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MlKitLanguageMapperTest {

    @Test
    fun `toMlKitCode maps supported ISO and region codes`() {
        assertEquals("th", MlKitLanguageMapper.toMlKitCode("th"))
        assertEquals("en", MlKitLanguageMapper.toMlKitCode("en-US"))
        assertEquals("ja", MlKitLanguageMapper.toMlKitCode("ja"))
        assertEquals("ja", MlKitLanguageMapper.toMlKitCode("jp"))
        assertEquals("es", MlKitLanguageMapper.toMlKitCode("ES"))
    }

    @Test
    fun `toMlKitCode returns null for unsupported ML Kit languages`() {
        assertNull(MlKitLanguageMapper.toMlKitCode("my"))
        assertNull(MlKitLanguageMapper.toMlKitCode("km"))
        assertNull(MlKitLanguageMapper.toMlKitCode("lo"))
        assertFalse(MlKitLanguageMapper.isSupported("my"))
        assertTrue(MlKitLanguageMapper.isSupported("th"))
    }

    @Test
    fun `findMissingDownloadedPacks detects missing source, target, or both`() {
        assertEquals(
            listOf("th", "en"),
            MlKitLanguageMapper.findMissingDownloadedPacks("th", "en", emptySet())
        )
        assertEquals(
            listOf("th"),
            MlKitLanguageMapper.findMissingDownloadedPacks("th", "en", setOf("en"))
        )
        assertEquals(
            emptyList<String>(),
            MlKitLanguageMapper.findMissingDownloadedPacks("th", "en", setOf("th", "en"))
        )
    }

    @Test
    fun `formatMissingPacksError points at the language packs screen`() {
        val single = MlKitLanguageMapper.formatMissingPacksError(listOf("th"))
        assertTrue(single.contains("Thai"))
        assertTrue(single.contains("language pack is not downloaded"))
        assertTrue(single.contains("Tap to open"))

        val both = MlKitLanguageMapper.formatMissingPacksError(listOf("th", "en"))
        assertTrue(both.contains("Thai and English"))
        assertTrue(both.contains("language packs are not downloaded"))
        assertTrue(both.contains("Tap to open"))
    }

    @Test
    fun `formatUnsupportedError mentions language name and alternatives`() {
        val msg = MlKitLanguageMapper.formatUnsupportedError(listOf("my"))
        assertTrue(msg.contains("Burmese"))
        assertTrue(msg.contains("Local ONNX"))
    }

    @Test
    fun `TranslationEngine model classification distinguishes offline and cloud models`() {
        assertTrue(TranslationEngine.isGoogleOfflineModel(TranslationEngine.MODEL_GOOGLE_OFFLINE))
        assertTrue(TranslationEngine.isOfflineModel(TranslationEngine.MODEL_GOOGLE_OFFLINE))
        assertFalse(TranslationEngine.isLocalOnnxModel(TranslationEngine.MODEL_GOOGLE_OFFLINE))

        assertTrue(TranslationEngine.isLocalOnnxModel("Local ONNX"))
        assertTrue(TranslationEngine.isOfflineModel("Local ONNX"))
        assertFalse(TranslationEngine.isGoogleOfflineModel("Local ONNX"))

        assertFalse(TranslationEngine.isOfflineModel("gpt-4o-mini"))
    }
}

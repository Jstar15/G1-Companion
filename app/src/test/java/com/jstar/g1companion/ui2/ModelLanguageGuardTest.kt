package com.jstar.g1companion.ui2

import com.jstar.g1companion.viewmodel.SettingsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Model selection is one "Local Offline (ONNX)" row; the language then picks its 1:1 ONNX bundle.
 * Local Offline therefore offers every language we ship a bundle for, while Native/cloud keep the
 * full list.
 */
class ModelLanguageGuardTest {

    private val all = mapOf(
        "English" to "en",
        "Thai" to "th",
        "Spanish" to "es",
        "French" to "fr"
    )
    private val offline = mapOf("English" to "en", "Thai" to "th", "Spanish" to "es")

    @Test
    fun `local offline exposes every language that has an onnx bundle`() {
        val filtered = SettingsViewModel.filterSourceLanguagesForModel(
            SettingsViewModel.MODEL_OFFLINE_THAI_ZIPFORMER,
            all
        )
        assertEquals(offline, filtered)
    }

    @Test
    fun `the resolved english bundle offers the same offline languages`() {
        val filtered = SettingsViewModel.filterSourceLanguagesForModel(
            SettingsViewModel.MODEL_OFFLINE_ENGLISH,
            all
        )
        assertEquals(offline, filtered)
    }

    @Test
    fun `the resolved spanish bundle offers the same offline languages`() {
        val filtered = SettingsViewModel.filterSourceLanguagesForModel(
            SettingsViewModel.MODEL_OFFLINE_SPANISH,
            all
        )
        assertEquals(offline, filtered)
    }

    @Test
    fun `spanish locks the source language to spanish`() {
        assertEquals("es", SettingsViewModel.lockedSourceLanguageForModel(SettingsViewModel.MODEL_OFFLINE_SPANISH))
        // Only the 1:1 bundles lock; Native and cloud models must stay free to pick any language.
        assertNull(SettingsViewModel.lockedSourceLanguageForModel("Native (Android)"))
    }

    @Test
    fun `picking spanish resolves to the spanish bundle not the thai fallback`() {
        assertEquals(
            SettingsViewModel.MODEL_OFFLINE_SPANISH,
            SettingsViewModel.resolveLocalOfflineModel("es")
        )
    }

    @Test
    fun `native and cloud models keep every supported language`() {
        assertEquals(
            all,
            SettingsViewModel.filterSourceLanguagesForModel("Native (Android)", all)
        )
        assertEquals(
            all,
            SettingsViewModel.filterSourceLanguagesForModel("gpt-realtime-2.1-mini", all)
        )
    }

    @Test
    fun `every offline language resolves to exactly one onnx bundle`() {
        val specs = com.jstar.g1companion.download.ZipformerModelSpec.ALL
        assertEquals(specs.size, specs.map { it.languageCode }.toSet().size)
        assertEquals(
            specs.map { it.modelName }.toSet(),
            specs.associate { it.languageCode to it.modelName }.values.toSet()
        )
    }

    @Test
    fun `picking local offline maps the current language or falls back to thai`() {
        assertEquals(
            SettingsViewModel.MODEL_OFFLINE_ENGLISH,
            SettingsViewModel.resolveLocalOfflineModel("en")
        )
        assertEquals(
            SettingsViewModel.MODEL_OFFLINE_THAI_ZIPFORMER,
            SettingsViewModel.resolveLocalOfflineModel("th")
        )
        // A language without a local bundle falls back to the Thai model.
        assertEquals(
            SettingsViewModel.MODEL_OFFLINE_THAI_ZIPFORMER,
            SettingsViewModel.resolveLocalOfflineModel("fr")
        )
    }
}

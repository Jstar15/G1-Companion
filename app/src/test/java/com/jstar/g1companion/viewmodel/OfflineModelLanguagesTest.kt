package com.jstar.g1companion.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Offline model -> language mapping, kept when the DSP tests moved to `:adaptive-speech-dsp`.
 * Local ONNX exposes every language that has a bundle; Native/cloud keep the full list.
 */
class OfflineModelLanguagesTest {

    @Test
    fun `local offline mode maps each supported language to its own onnx bundle`() {
        val thai = SettingsViewModel.MODEL_OFFLINE_THAI_ZIPFORMER
        val english = SettingsViewModel.MODEL_OFFLINE_ENGLISH
        assertEquals("th", SettingsViewModel.lockedSourceLanguageForModel(thai))
        assertEquals("en", SettingsViewModel.lockedSourceLanguageForModel(english))

        // Local Offline exposes every language that has a bundle (Thai + English), not just one.
        val all = mapOf("Thai" to "th", "English" to "en", "French" to "fr")
        val offeredOffline = com.jstar.g1companion.viewmodel.SettingsViewModel
            .filterSourceLanguagesForModel(thai, all)
        assertEquals(setOf("th", "en"), offeredOffline.values.toSet())
        assertEquals(
            setOf("th", "en"),
            com.jstar.g1companion.viewmodel.SettingsViewModel
                .filterSourceLanguagesForModel(english, all).values.toSet()
        )

        // Native / cloud keep the full language list.
        assertEquals(
            setOf("th", "en", "fr"),
            com.jstar.g1companion.viewmodel.SettingsViewModel
                .filterSourceLanguagesForModel("gpt-realtime-2.1-mini", all).values.toSet()
        )
        assertEquals(null, SettingsViewModel.lockedSourceLanguageForModel("Native (Android)"))
    }
}

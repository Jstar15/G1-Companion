package com.example.fahrplan.ui2

import com.example.fahrplan.viewmodel.SettingsViewModel
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The transcription model dictates which source languages may be offered: the offline Zipformer
 * models are single-language, Native/cloud keep the full list.
 */
class ModelLanguageGuardTest {

    private val all = mapOf("English" to "en", "Thai" to "th", "French" to "fr")

    @Test
    fun `thai offline model only offers thai`() {
        val filtered = SettingsViewModel.filterSourceLanguagesForModel(
            SettingsViewModel.MODEL_OFFLINE_THAI_ZIPFORMER,
            all
        )
        assertEquals(mapOf("Thai" to "th"), filtered)
    }

    @Test
    fun `english offline model only offers english`() {
        val filtered = SettingsViewModel.filterSourceLanguagesForModel(
            SettingsViewModel.MODEL_OFFLINE_ENGLISH,
            all
        )
        assertEquals(mapOf("English" to "en"), filtered)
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
}

package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.screens.languageLabel
import com.jstar.g1companion.ui2.screens.nllbLanguageOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Language options for the Text Translate picker. */
class LanguagesTest {

    @Test
    fun `nllb codes map to readable names`() {
        assertEquals("English", languageLabel("eng_Latn"))
        assertEquals("Spanish", languageLabel("spa_Latn"))
        assertEquals("Thai", languageLabel("tha_Thai"))
    }

    @Test
    fun `unknown codes fall back to the raw tag`() {
        assertEquals("zzz_Latn", languageLabel("zzz_Latn"))
    }

    @Test
    fun `options are sorted and cover the model set`() {
        val options = nllbLanguageOptions()
        assertEquals(options.sortedBy { it.label }, options)
        assertTrue(options.any { it.code == "eng_Latn" })
        assertTrue(options.size >= 40)
    }
}

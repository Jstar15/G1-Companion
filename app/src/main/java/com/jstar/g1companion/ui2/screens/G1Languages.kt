package com.jstar.g1companion.ui2.screens

import com.jstar.g1companion.translator.NllbMapping
import java.util.Locale

/** One selectable translation language: NLLB code plus its English display name. */
data class G1LanguageOption(val code: String, val label: String)

/**
 * The languages the on-device NLLB model supports, ordered alphabetically by display name.
 *
 * Derived from [NllbMapping] so the picker can never offer a language the model cannot translate.
 */
fun nllbLanguageOptions(): List<G1LanguageOption> =
    NllbMapping.supportedNllbCodes
        .map { code -> G1LanguageOption(code, languageLabel(code)) }
        .sortedBy { it.label }

/** `eng_Latn` -> `English`; unknown tags fall back to the raw code. */
fun languageLabel(code: String): String {
    val tag = code.substringBefore('_')
    val locale = Locale.forLanguageTag(tag)
    val name = locale.getDisplayLanguage(Locale.ENGLISH)
    return if (name.isBlank() || name.equals(tag, true)) code else name.replaceFirstChar { it.uppercase() }
}

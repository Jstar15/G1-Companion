package com.jstar.g1companion.transcribe

/**
 * The language the assistant's speech recognition listens for.
 *
 * The realtime model detects the language itself, but the DeepSeek chat mode runs the regular
 * recogniser in front of the chat request, and that recogniser needs to be told which language to
 * decode. English is the default: it is what most people speak to an assistant, and it is the only
 * bundle that ships pre-tuned in every ASR backend.
 */
object AssistantLanguage {

    const val DEFAULT_CODE = "en"

    /** Display name for [code], or the upper-cased code when it is not in the catalogue. */
    fun label(code: String?, namesByCode: Map<String, String>): String {
        val normalized = code?.trim()?.lowercase().orEmpty()
        if (normalized.isEmpty()) return namesByCode[DEFAULT_CODE] ?: DEFAULT_CODE.uppercase()
        return namesByCode[normalized] ?: normalized.uppercase()
    }

    /**
     * Code -> display name map derived from the settings catalogue (`name -> code`), which is the
     * shape the settings already store.
     */
    fun namesByCode(supportedLanguages: Map<String, String>): Map<String, String> =
        supportedLanguages.entries.associate { (name, code) -> code.lowercase() to name }

    /** Resolves a stored code to a value that is guaranteed to be usable. */
    fun normalize(code: String?): String =
        code?.trim()?.lowercase()?.takeIf { it.length == 2 || it.contains('_') } ?: DEFAULT_CODE
}

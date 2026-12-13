package com.jstar.g1companion.translator

/**
 * Turns an OpenAI HTTP failure into a message the user can act on.
 *
 * The live Translate screen used to show nothing at all when the cloud call failed: the engine set its
 * error flow but the screen only rendered the view model's start-up error, so transcription carried on
 * and no translation ever appeared (a real case: HTTP 429 with `credit_balance_exhausted`, i.e. an
 * account with no credits left).
 *
 * A 429 in particular is ambiguous - rate limiting and exhausted credits share the status code - so the
 * response body is inspected to tell the two apart.
 */
object OpenAiErrorMessages {

    const val BILLING_URL = "https://platform.openai.com/settings/organization/billing"
    const val DEEPSEEK_BILLING_URL = "https://platform.deepseek.com/top_up"

    /** Body markers OpenAI uses when the account is out of credits/quota. */
    private val QUOTA_MARKERS = listOf(
        "insufficient_quota",
        "credit_balance_exhausted",
        "exceeded your current quota",
        "no credits remaining",
        "insufficient balance",
        "insufficient_balance"
    )

    fun forStatus(
        code: Int,
        body: String? = null,
        provider: TranslationProvider = TranslationProvider.OPENAI
    ): String {
        val name = provider.displayName
        val billing = if (provider == TranslationProvider.DEEPSEEK) DEEPSEEK_BILLING_URL else BILLING_URL
        return when (code) {
            401, 403 -> "Invalid $name API key (HTTP $code). Open Settings \u2192 API Keys to update it."
            // DeepSeek reports an empty balance as 402; OpenAI uses 429 with a quota body.
            402, 429 -> if (isQuotaExhausted(body) || code == 402) {
                "Your $name account has no credits left (HTTP $code). Add credits at $billing, " +
                    "or switch Translate Model to Local ONNX or Google Offline in Settings \u2192 " +
                    "Translate - both are free and work offline."
            } else {
                "$name rate limit hit (HTTP $code). Wait a moment, or switch Translate Model to " +
                    "Local ONNX or Google Offline in Settings \u2192 Translate."
            }
            404 -> "The selected $name model is not available (HTTP $code). Choose another model in " +
                "Settings \u2192 Translate."
            500, 502, 503, 504 -> "$name is unavailable right now (HTTP $code). Try again, or switch " +
                "Translate Model to Local ONNX or Google Offline in Settings \u2192 Translate."
            else -> "$name translation failed (HTTP $code). Check your connection or API settings."
        }
    }

    /** Message shown when the selected model has no key configured for its provider. */
    fun missingKey(provider: TranslationProvider = TranslationProvider.OPENAI): String =
        "${provider.displayName} API key is missing. Open Settings \u2192 API Keys to add your " +
            "${provider.displayName} key, or switch Translate Model to Local ONNX or Google Offline."

    fun isQuotaExhausted(body: String?): Boolean {
        if (body.isNullOrBlank()) return false
        val lower = body.lowercase()
        return QUOTA_MARKERS.any { lower.contains(it) }
    }
}

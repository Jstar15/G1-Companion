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

    /** Body markers OpenAI uses when the account is out of credits/quota. */
    private val QUOTA_MARKERS = listOf(
        "insufficient_quota",
        "credit_balance_exhausted",
        "exceeded your current quota",
        "no credits remaining"
    )

    fun forStatus(code: Int, body: String? = null): String = when (code) {
        401, 403 -> "Invalid OpenAI API key (HTTP $code). Open Settings to update your API key."
        429 -> if (isQuotaExhausted(body)) {
            "Your OpenAI account has no credits left (HTTP 429). Add credits at $BILLING_URL, " +
                "or switch Translate Model to Local ONNX or Google Offline in Settings \u2192 Translate " +
                "- both are free and work offline."
        } else {
            "OpenAI rate limit hit (HTTP 429). Wait a moment, or switch Translate Model to Local " +
                "ONNX or Google Offline in Settings \u2192 Translate."
        }
        404 -> "The selected OpenAI model is not available (HTTP 404). Choose another model in " +
            "Settings \u2192 Translate."
        500, 502, 503, 504 -> "OpenAI is unavailable right now (HTTP $code). Try again, or switch " +
            "Translate Model to Local ONNX or Google Offline in Settings \u2192 Translate."
        else -> "OpenAI translation failed (HTTP $code). Check your connection or API settings."
    }

    fun isQuotaExhausted(body: String?): Boolean {
        if (body.isNullOrBlank()) return false
        val lower = body.lowercase()
        return QUOTA_MARKERS.any { lower.contains(it) }
    }
}

package com.jstar.g1companion.translator

/**
 * Which HTTP provider a translate-model string belongs to.
 *
 * Everything except the on-device engines talks the OpenAI chat-completions protocol, so adding
 * DeepSeek is a base URL + key pair, not a second code path. Kept pure so the routing and the
 * "which key is missing" logic are unit-testable.
 */
enum class TranslationProvider(
    val displayName: String,
    val endpoint: String,
    /** Minimum chars a stored key needs before it is worth sending. */
    val keyPrefix: String
) {
    OPENAI(
        displayName = "OpenAI",
        endpoint = "https://api.openai.com/v1/chat/completions",
        keyPrefix = "sk-"
    ),
    DEEPSEEK(
        displayName = "DeepSeek",
        endpoint = "https://api.deepseek.com/v1/chat/completions",
        keyPrefix = "sk-"
    );

    companion object {
        /**
         * Models are addressed as `<provider-prefixed name>`; anything that is not a DeepSeek model
         * keeps using OpenAI, which is the historical behaviour.
         */
        @JvmStatic
        fun forModel(model: String?): TranslationProvider =
            if (model?.trim()?.lowercase()?.startsWith("deepseek") == true) DEEPSEEK else OPENAI

        /** True when the model is one of DeepSeek's chat models. */
        @JvmStatic
        fun isDeepSeekModel(model: String?): Boolean = forModel(model) == DEEPSEEK
    }
}

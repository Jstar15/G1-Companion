package com.jstar.g1companion.utils.textstabilizer

object ChunkingStrategyFactory {
    fun getStrategy(languageCode: String, timeoutMs: Long = 1000L): ChunkingStrategy {
        val baseCode = languageCode.lowercase().take(2)
        return when (baseCode) {
            "th" -> ThaiChunkingStrategy(timeoutMs = timeoutMs)
            "en" -> EnglishChunkingStrategy(timeoutMs = timeoutMs)
            // Everything else (CJK, French, German, Spanish, ...) used to fall through to the English
            // strategy, which splits on English connectives and misses `。！？`. StandardChunkingStrategy
            // exists for exactly this case and was dead code.
            else -> StandardChunkingStrategy(timeoutMs = timeoutMs)
        }
    }
}

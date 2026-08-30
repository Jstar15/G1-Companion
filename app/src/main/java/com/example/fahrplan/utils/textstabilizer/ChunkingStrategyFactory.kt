package com.example.fahrplan.utils.textstabilizer

object ChunkingStrategyFactory {
    fun getStrategy(languageCode: String, timeoutMs: Long = 1000L): ChunkingStrategy {
        val baseCode = languageCode.lowercase().take(2)
        return when (baseCode) {
            "th" -> ThaiChunkingStrategy(timeoutMs = timeoutMs)
            "en" -> EnglishChunkingStrategy(timeoutMs = timeoutMs)
            else -> EnglishChunkingStrategy(timeoutMs = timeoutMs)
        }
    }
}

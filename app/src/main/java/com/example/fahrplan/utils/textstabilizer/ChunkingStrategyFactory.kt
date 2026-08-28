package com.example.fahrplan.utils.textstabilizer

object ChunkingStrategyFactory {
    fun getStrategy(languageCode: String): ChunkingStrategy {
        val baseCode = languageCode.lowercase().take(2)
        return when (baseCode) {
            "th" -> ThaiChunkingStrategy()
            else -> StandardChunkingStrategy()
        }
    }
}

package com.example.fahrplan.utils.textstabilizer

object ChunkingStrategyFactory {
    fun getStrategy(languageCode: String): ChunkingStrategy {
        return when (languageCode.lowercase()) {
            "th" -> ThaiChunkingStrategy()
            else -> StandardChunkingStrategy()
        }
    }
}

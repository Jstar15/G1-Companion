package com.g1.companion.v2.factory

import android.content.Context
import com.g1.companion.v2.config.AppConfiguration
import com.g1.companion.v2.enums.TranslationModel
import com.g1.companion.v2.interfaces.TranslatorService
import com.g1.companion.v2.services.GoogleTranslator
import com.g1.companion.v2.services.MLKitTranslator
import com.g1.companion.v2.services.OpenAiTranslator

object TranslatorFactory {

    fun create(
        config: AppConfiguration,
        context: Context
    ): TranslatorService {
        return when (config.translationService) {
            TranslationModel.GPT_4O_MINI -> OpenAiTranslator(config.openAiApiKey, "gpt-4o-mini")
            TranslationModel.GPT_4O -> OpenAiTranslator(config.openAiApiKey, "gpt-4o")
            TranslationModel.GPT_35_TURBO -> OpenAiTranslator(config.openAiApiKey, "gpt-3.5-turbo")
            TranslationModel.GOOGLE_ONLINE -> GoogleTranslator()
            TranslationModel.OFFLINE_MLKIT -> MLKitTranslator(context)
            TranslationModel.MOCK -> MockTranslatorService()
        }
    }
}

class MockTranslatorService : TranslatorService {
    override suspend fun translate(
        text: String,
        sourceLang: String,
        targetLang: String,
        contextHistory: List<String>
    ): Result<String> {
        return Result.success("[Translated to $targetLang]: $text")
    }
}

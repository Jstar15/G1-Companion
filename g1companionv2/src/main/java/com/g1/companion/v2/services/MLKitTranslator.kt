package com.g1.companion.v2.services

import android.content.Context
import com.g1.companion.v2.interfaces.TranslatorService
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MLKitTranslator(private val context: Context) : TranslatorService {

    override suspend fun translate(
        text: String,
        sourceLang: String,
        targetLang: String,
        contextHistory: List<String>
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(sourceLang)
                .setTargetLanguage(targetLang)
                .build()

            val translator = Translation.getClient(options)
            val deferred = CompletableDeferred<Result<String>>()

            val conditions = DownloadConditions.Builder().build()
            translator.downloadModelIfNeeded(conditions)
                .addOnSuccessListener {
                    translator.translate(text)
                        .addOnSuccessListener { result ->
                            deferred.complete(Result.success(result))
                            translator.close()
                        }
                        .addOnFailureListener { e ->
                            deferred.complete(Result.failure(e))
                            translator.close()
                        }
                }
                .addOnFailureListener { e ->
                    deferred.complete(Result.failure(e))
                    translator.close()
                }

            deferred.await()
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

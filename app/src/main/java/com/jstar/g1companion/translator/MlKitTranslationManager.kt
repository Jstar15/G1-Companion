package com.jstar.g1companion.translator

import android.util.Log
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Pure, JVM unit-testable mapping and error formatting for Google ML Kit On-Device Translation.
 */
object MlKitLanguageMapper {

    /**
     * Maps app language codes (from SettingsViewModel.supportedLanguages) to ML Kit BCP-47 codes.
     * Languages absent from this map are not supported by Google ML Kit offline translation.
     */
    private val appCodeToMlKitCode: Map<String, String> = mapOf(
        "ar" to TranslateLanguage.ARABIC,
        "bn" to TranslateLanguage.BENGALI,
        "zh" to TranslateLanguage.CHINESE,
        "cs" to TranslateLanguage.CZECH,
        "da" to TranslateLanguage.DANISH,
        "nl" to TranslateLanguage.DUTCH,
        "en" to TranslateLanguage.ENGLISH,
        "fi" to TranslateLanguage.FINNISH,
        "fr" to TranslateLanguage.FRENCH,
        "de" to TranslateLanguage.GERMAN,
        "el" to TranslateLanguage.GREEK,
        "gu" to TranslateLanguage.GUJARATI,
        "he" to TranslateLanguage.HEBREW,
        "hi" to TranslateLanguage.HINDI,
        "hu" to TranslateLanguage.HUNGARIAN,
        "id" to TranslateLanguage.INDONESIAN,
        "it" to TranslateLanguage.ITALIAN,
        "ja" to TranslateLanguage.JAPANESE,
        "jp" to TranslateLanguage.JAPANESE,
        "kn" to TranslateLanguage.KANNADA,
        "ko" to TranslateLanguage.KOREAN,
        "ms" to TranslateLanguage.MALAY,
        "mr" to TranslateLanguage.MARATHI,
        "no" to TranslateLanguage.NORWEGIAN,
        "pl" to TranslateLanguage.POLISH,
        "pt" to TranslateLanguage.PORTUGUESE,
        "ro" to TranslateLanguage.ROMANIAN,
        "ru" to TranslateLanguage.RUSSIAN,
        "es" to TranslateLanguage.SPANISH,
        "sv" to TranslateLanguage.SWEDISH,
        "tl" to TranslateLanguage.TAGALOG,
        "ta" to TranslateLanguage.TAMIL,
        "te" to TranslateLanguage.TELUGU,
        "th" to TranslateLanguage.THAI,
        "tr" to TranslateLanguage.TURKISH,
        "uk" to TranslateLanguage.UKRAINIAN,
        "ur" to TranslateLanguage.URDU,
        "vi" to TranslateLanguage.VIETNAMESE,
        // ISO 639 aliases the Android/ML Kit language pickers still emit.
        "iw" to TranslateLanguage.HEBREW,
        "in" to TranslateLanguage.INDONESIAN,
        "nb" to TranslateLanguage.NORWEGIAN,
        "fil" to TranslateLanguage.TAGALOG
    )

    fun toMlKitCode(appCode: String): String? {
        val normalized = appCode.trim().lowercase().substringBefore('-')
        return appCodeToMlKitCode[normalized]
    }

    fun isSupported(appCode: String): Boolean = toMlKitCode(appCode) != null

    /**
     * Returns the list of app language codes from [sourceAppCode] and [targetAppCode]
     * that are NOT supported by ML Kit.
     */
    fun findUnsupportedLanguages(sourceAppCode: String, targetAppCode: String): List<String> {
        val missing = mutableListOf<String>()
        if (!isSupported(sourceAppCode)) missing.add(sourceAppCode)
        if (!sourceAppCode.equals(targetAppCode, ignoreCase = true) && !isSupported(targetAppCode)) {
            missing.add(targetAppCode)
        }
        return missing
    }

    /**
     * Returns the list of ML Kit language codes required for translating between
     * [sourceAppCode] and [targetAppCode] that are missing from [downloadedMlKitCodes].
     */
    fun findMissingDownloadedPacks(
        sourceAppCode: String,
        targetAppCode: String,
        downloadedMlKitCodes: Set<String>
    ): List<String> {
        val src = toMlKitCode(sourceAppCode) ?: return emptyList()
        val tgt = toMlKitCode(targetAppCode) ?: return emptyList()
        val required = linkedSetOf(src, tgt)
        return required.filter { it !in downloadedMlKitCodes }
    }

    fun formatUnsupportedError(unsupportedAppCodes: List<String>): String {
        val names = unsupportedAppCodes.map { TranslationPromptBuilder.resolveLanguageName(it) }.distinct()
        val joined = names.joinToString(" and ")
        return "Google Offline translation does not support $joined. Switch to Local ONNX or a cloud model."
    }

    fun formatMissingPacksError(missingMlKitCodes: List<String>): String {
        val names = missingMlKitCodes.map { TranslationPromptBuilder.resolveLanguageName(it) }.distinct()
        val joined = names.joinToString(" and ")
        val packWord = if (names.size == 1) "language pack is" else "language packs are"
        return "Offline Google $joined $packWord not downloaded. Tap to open the language packs and download it."
    }
}

sealed class MlKitTranslateResult {
    data class Success(val translatedText: String) : MlKitTranslateResult()
    data class MissingLanguagePacks(val missingCodes: List<String>, val message: String) : MlKitTranslateResult()
    data class UnsupportedLanguage(val unsupportedCodes: List<String>, val message: String) : MlKitTranslateResult()
    data class Failure(val message: String) : MlKitTranslateResult()
}

/**
 * Manages Google ML Kit on-device translation language packs and offline inference.
 * Never silently downloads models during live translation; missing packs return a clear error
 * so the UI can direct the user to Settings to download them.
 */
class MlKitTranslationManager {

    private val modelManager: RemoteModelManager by lazy { RemoteModelManager.getInstance() }

    private val _downloadedLanguages = MutableStateFlow<Set<String>>(emptySet())
    val downloadedLanguages = _downloadedLanguages.asStateFlow()

    private val _downloadingLanguages = MutableStateFlow<Set<String>>(emptySet())
    val downloadingLanguages = _downloadingLanguages.asStateFlow()

    private val _packError = MutableStateFlow<String?>(null)
    val packError = _packError.asStateFlow()

    private val translatorLock = Any()
    private var cachedPair: Pair<String, String>? = null
    private var cachedTranslator: com.google.mlkit.nl.translate.Translator? = null

    /**
     * Last pair known to have both packs on device. `checkPairReadiness` runs for every phrase and
     * used to issue a `getDownloadedModels` IPC each time; once a pair is confirmed it is trusted
     * until a pack is downloaded/deleted or the pair changes.
     */
    @Volatile
    private var verifiedPair: Pair<String, String>? = null

    fun clearPackError() {
        _packError.value = null
    }

    suspend fun refreshDownloadedModels(): Set<String> {
        return suspendCancellableCoroutine { cont ->
            modelManager.getDownloadedModels(TranslateRemoteModel::class.java)
                .addOnSuccessListener { models ->
                    val codes = models.map { it.language }.toSet()
                    _downloadedLanguages.value = codes
                    if (cont.isActive) cont.resume(codes)
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "Failed to query downloaded ML Kit models", e)
                    if (cont.isActive) cont.resume(_downloadedLanguages.value)
                }
        }
    }

    suspend fun isPackDownloaded(appLangCode: String): Boolean {
        val mlKitCode = MlKitLanguageMapper.toMlKitCode(appLangCode) ?: return false
        val model = TranslateRemoteModel.Builder(mlKitCode).build()
        return suspendCancellableCoroutine { cont ->
            modelManager.isModelDownloaded(model)
                .addOnSuccessListener { isDownloaded ->
                    if (isDownloaded) {
                        _downloadedLanguages.update { it + mlKitCode }
                    }
                    if (cont.isActive) cont.resume(isDownloaded)
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "Failed to check ML Kit model $mlKitCode", e)
                    if (cont.isActive) cont.resume(false)
                }
        }
    }

    suspend fun checkPairReadiness(sourceAppCode: String, targetAppCode: String): MlKitTranslateResult? {
        val unsupported = MlKitLanguageMapper.findUnsupportedLanguages(sourceAppCode, targetAppCode)
        if (unsupported.isNotEmpty()) {
            return MlKitTranslateResult.UnsupportedLanguage(
                unsupported,
                MlKitLanguageMapper.formatUnsupportedError(unsupported)
            )
        }
        val srcCode = MlKitLanguageMapper.toMlKitCode(sourceAppCode)!!
        val tgtCode = MlKitLanguageMapper.toMlKitCode(targetAppCode)!!
        if (srcCode == tgtCode) return null
        if (verifiedPair == (srcCode to tgtCode)) return null

        val downloaded = refreshDownloadedModels()
        val missing = MlKitLanguageMapper.findMissingDownloadedPacks(sourceAppCode, targetAppCode, downloaded)
        if (missing.isNotEmpty()) {
            verifiedPair = null
            return MlKitTranslateResult.MissingLanguagePacks(
                missing,
                MlKitLanguageMapper.formatMissingPacksError(missing)
            )
        }
        verifiedPair = srcCode to tgtCode
        return null
    }

    suspend fun downloadLanguagePack(appLangCode: String): Result<Unit> {
        val mlKitCode = MlKitLanguageMapper.toMlKitCode(appLangCode)
            ?: return Result.failure(IllegalArgumentException(MlKitLanguageMapper.formatUnsupportedError(listOf(appLangCode))))

        _packError.value = null
        // Atomic update: `value = value + code` lost a concurrent download's entry because two
        // coroutines could read the same old set.
        _downloadingLanguages.update { it + mlKitCode }

        val model = TranslateRemoteModel.Builder(mlKitCode).build()
        val conditions = DownloadConditions.Builder().build()

        return try {
            suspendCancellableCoroutine { cont ->
                modelManager.download(model, conditions)
                    .addOnSuccessListener {
                        _downloadedLanguages.update { it + mlKitCode }
                        _downloadingLanguages.update { it - mlKitCode }
                        verifiedPair = null
                        Log.d(TAG, "Downloaded ML Kit language pack: $mlKitCode")
                        if (cont.isActive) cont.resume(Result.success(Unit))
                    }
                    .addOnFailureListener { e ->
                        _downloadingLanguages.update { it - mlKitCode }
                        val langName = TranslationPromptBuilder.resolveLanguageName(appLangCode)
                        val msg = "Failed to download $langName pack: ${e.localizedMessage ?: "Check internet connection."}"
                        _packError.value = msg
                        Log.e(TAG, msg, e)
                        if (cont.isActive) cont.resume(Result.failure(e))
                    }
            }
        } catch (e: CancellationException) {
            _downloadingLanguages.update { it - mlKitCode }
            throw e
        } catch (e: Exception) {
            _downloadingLanguages.update { it - mlKitCode }
            val msg = "Failed to download language pack: ${e.localizedMessage ?: "Unknown error"}"
            _packError.value = msg
            Result.failure(e)
        }
    }

    suspend fun deleteLanguagePack(appLangCode: String): Result<Unit> {
        val mlKitCode = MlKitLanguageMapper.toMlKitCode(appLangCode)
            ?: return Result.success(Unit)

        _packError.value = null
        val model = TranslateRemoteModel.Builder(mlKitCode).build()

        synchronized(translatorLock) {
            val pair = cachedPair
            if (pair != null && (pair.first == mlKitCode || pair.second == mlKitCode)) {
                cachedTranslator?.close()
                cachedTranslator = null
                cachedPair = null
            }
        }

        return suspendCancellableCoroutine { cont ->
            modelManager.deleteDownloadedModel(model)
                .addOnSuccessListener {
                    _downloadedLanguages.update { it - mlKitCode }
                    // The readiness check caches the last verified pair. Deleting an active pack left
                    // checkPairReadiness() reporting "ready" forever, so the next translation failed
                    // inside ML Kit instead of prompting for the pack again.
                    verifiedPair = null
                    Log.d(TAG, "Deleted ML Kit language pack: $mlKitCode")
                    if (cont.isActive) cont.resume(Result.success(Unit))
                }
                .addOnFailureListener { e ->
                    val langName = TranslationPromptBuilder.resolveLanguageName(appLangCode)
                    val msg = "Failed to delete $langName pack: ${e.localizedMessage ?: "Unknown error"}"
                    _packError.value = msg
                    Log.e(TAG, msg, e)
                    if (cont.isActive) cont.resume(Result.failure(e))
                }
        }
    }

    suspend fun translateOffline(
        text: String,
        sourceAppCode: String,
        targetAppCode: String
    ): MlKitTranslateResult {
        val readinessError = checkPairReadiness(sourceAppCode, targetAppCode)
        if (readinessError != null) return readinessError

        val srcCode = MlKitLanguageMapper.toMlKitCode(sourceAppCode)!!
        val tgtCode = MlKitLanguageMapper.toMlKitCode(targetAppCode)!!
        if (srcCode == tgtCode) {
            return MlKitTranslateResult.Success(text)
        }

        val translator = getOrCreateTranslator(srcCode, tgtCode)
        return suspendCancellableCoroutine { cont ->
            translator.translate(text)
                .addOnSuccessListener { translated ->
                    if (cont.isActive) cont.resume(MlKitTranslateResult.Success(translated))
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "ML Kit offline translation failed ($srcCode->$tgtCode)", e)
                    if (cont.isActive) {
                        cont.resume(
                            MlKitTranslateResult.Failure(
                                "Google Offline translation failed: ${e.localizedMessage ?: "Ensure language packs are downloaded in Models."}"
                            )
                        )
                    }
                }
        }
    }

    private fun getOrCreateTranslator(srcCode: String, tgtCode: String): com.google.mlkit.nl.translate.Translator {
        synchronized(translatorLock) {
            val pair = srcCode to tgtCode
            val existing = cachedTranslator
            if (cachedPair == pair && existing != null) {
                return existing
            }
            existing?.close()
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(srcCode)
                .setTargetLanguage(tgtCode)
                .build()
            val created = Translation.getClient(options)
            cachedPair = pair
            cachedTranslator = created
            return created
        }
    }

    fun close() {
        synchronized(translatorLock) {
            cachedTranslator?.close()
            cachedTranslator = null
            cachedPair = null
        }
    }

    companion object {
        private const val TAG = "MlKitTranslationMgr"
    }
}

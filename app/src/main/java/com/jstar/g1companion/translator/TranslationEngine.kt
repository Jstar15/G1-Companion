package com.jstar.g1companion.translator

import android.content.Context
import android.util.Log
import com.jstar.g1companion.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import com.jstar.g1companion.utils.G1HttpClient
import org.json.JSONArray
import org.json.JSONObject

data class TranslatedPhrase(
    val originalText: String,
    val translatedText: String,
    val confidence: String,
    val id: Long = System.nanoTime(),
    val isSpeakerChange: Boolean = false,
    val isFinal: Boolean = true
)

class TranslationEngine(
    var apiKey: String,
    private val scope: CoroutineScope,
    private val context: Context,
    private val mlKitManager: MlKitTranslationManager = MlKitTranslationManager()
) {
    companion object {
        const val MODEL_GOOGLE_OFFLINE = "Google Offline (ML Kit)"
        /** DeepSeek chat-completions models (fast, cheap; needs its own API key). */
        const val MODEL_DEEPSEEK_CHAT = "deepseek-chat"
        const val MODEL_DEEPSEEK_REASONER = "deepseek-reasoner"

        /** Upper bound for [localTranslationCache]; a long session generated unbounded keys. */
        private const val MAX_LOCAL_CACHE_ENTRIES = 256

        fun isLocalOnnxModel(model: String): Boolean = model.startsWith("Local", ignoreCase = true)
        fun isGoogleOfflineModel(model: String): Boolean = model.startsWith("Google Offline", ignoreCase = true)
        fun isOfflineModel(model: String): Boolean = isLocalOnnxModel(model) || isGoogleOfflineModel(model)
    }

    private val _isLocalInitializing = MutableStateFlow(false)
    val isLocalInitializing = _isLocalInitializing.asStateFlow()

    private val _apiError = MutableStateFlow<String?>(null)
    val apiError = _apiError.asStateFlow()

    fun clearError() {
        _apiError.value = null
    }

    var model: String = "gpt-4o-mini"
        set(value) {
            if (field != value) {
                field = value
                if (value.startsWith("Local", ignoreCase = true)) {
                    ensureLocalTranslatorInitialized()
                }
            }
        }

    @Volatile var isSpeakerChangeEnabled: Boolean = true
    /** DeepSeek key, used when [model] is a deepseek-* model. Empty means "not configured". */
    @Volatile var deepSeekApiKey: String = ""

    private var localTranslator: Translator? = null
    private var isLocalTranslatorInitializing = false

    private val client: OkHttpClient = G1HttpClient.client(connectSec = 10, readSec = 20)

    // Compact rolling context for natural, ASR-error-resilient translations
    private val contextLock = Any()
    private val contextBuffer = mutableListOf<ContextTurn>()
    private val inFlightRawTurns = mutableListOf<Pair<Long, Pair<String, String>>>() // phraseId -> (timingTag, raw)
    var maxContextSize = 8
    /** Same fragment re-emitted inside this window is treated as one utterance, not two. */
    private val repeatSuppressWindowMs = 2_500L
    private var lastQueuedTimestampMs: Long = 0L
    // Guards against a fast recognizer emitting the same fragment twice within one breath.
    private var lastQueuedText: String = ""
    private var lastQueuedTextAtMs: Long = 0L
    // Previous utterance text/time for the local turn detector (see SpeakerTurnDetector).
    // Kept separate from lastQueuedTimestampMs, which only advances for phrases that reached the
    // model: a cache hit must not widen the measured gap into a false turn change.
    private var lastUtteranceText: String = ""
    private var lastUtteranceAtMs: Long = 0L
    private val speakerTurnDetector = SpeakerTurnDetector()

    /** Minimum gap between partial local-translation UI updates (throttles recomposition). */
    private val localPartialThrottleMs = 90L

    /** Last time a partial local hypothesis reached the UI. */
    private var lastLocalPartialAtMs = 0L
    private val clearGeneration = AtomicLong(0L)

    // Parallel cloud HTTP calls (up to 3 in-flight); each outcome commits as soon as it returns
    private val cloudConcurrency = Semaphore(3)
    private val pendingCloudCommits = Channel<Deferred<CloudTranslationOutcome?>>(Channel.UNLIMITED)

    /**
     * Bounded cache of local (NLLB) translations. It used to grow for the life of the engine, and
     * every distinct ASR fragment of a long session stayed in memory.
     *
     * [BoundedLruCache] also serializes access: an `accessOrder = true` LinkedHashMap mutates itself
     * on every read, so unsynchronized gets on the UI thread racing puts on the IO thread could throw
     * ConcurrentModificationException.
     */
    private val localTranslationCache = BoundedLruCache<String, String>(MAX_LOCAL_CACHE_ENTRIES)

    private val _translatedPhrases = MutableStateFlow<List<TranslatedPhrase>>(emptyList())
    val translatedPhrases = _translatedPhrases.asStateFlow()

    private val translationQueue = Channel<TranslationRequest>(Channel.UNLIMITED)

    private data class TranslationRequest(
        val originalText: String,
        val phraseId: Long,
        val sourceLang: String,
        val targetLang: String,
        val timingTag: String,
        val generation: Long
    )

    private data class CloudTranslationOutcome(
        val request: TranslationRequest,
        val translatedText: String,
        val confidence: String,
        val correction: String,
        val newSpeaker: Boolean = false
    )

    init {
        if (model.startsWith("Local", ignoreCase = true)) {
            ensureLocalTranslatorInitialized()
        }

        // Commit each translation the moment its own HTTP call returns.
        //
        // This used to be a strict FIFO committer: it awaited the in-flight calls in submission order,
        // so ONE slow request (a DeepSeek tail, a retry, a 429) held back every later phrase that had
        // already finished. On device that showed up as "nothing for a few seconds, then three lines
        // appear at once", because the queue drained in a burst as soon as the head arrived.
        //
        // Ordering is preserved in the UI by phrase id (see commitCloudOutcome), so committing out of
        // order only changes *when* a line appears, never where it sits.
        scope.launch(Dispatchers.Default) {
            for (deferred in pendingCloudCommits) {
                // One collector coroutine per call: a slow head cannot block its siblings.
                launch {
                    val outcome = try {
                        deferred.await()
                    } catch (e: Exception) {
                        Log.e("TranslationEngine", "Cloud commit await error", e)
                        null
                    }
                    if (outcome != null) {
                        commitCloudOutcome(outcome)
                    }
                }
            }
        }

        scope.launch(Dispatchers.IO) {
            for (request in translationQueue) {
                processTranslation(request)
            }
        }
    }

    fun ensureLocalTranslatorInitialized(onRequestFinished: (() -> Unit)? = null) {
        if (!model.startsWith("Local", ignoreCase = true)) return
        if (localTranslator != null) {
            onRequestFinished?.invoke()
            return
        }
        if (isLocalTranslatorInitializing) return

        isLocalTranslatorInitializing = true
        _isLocalInitializing.value = true

        localTranslator = Translator(context, Translator.NLLB_CACHE, object : Translator.InitListener {
            override fun onInitializationFinished() {
                isLocalTranslatorInitializing = false
                _isLocalInitializing.value = false
                Log.d("TranslationEngine", "Local translator initialized successfully")
                onRequestFinished?.invoke()
            }

            override fun onError(reasons: IntArray, value: Long) {
                isLocalTranslatorInitializing = false
                _isLocalInitializing.value = false
                Log.e("TranslationEngine", "Local translator init failed: ${reasons.joinToString()}")
            }
        })
    }

    fun queueTranslation(
        text: String,
        sourceLang: String,
        targetLang: String,
        speakerChanged: Boolean = false
    ) {
        val trimmedText = text.trim()
        if (trimmedText.isEmpty()) return

        // A fast recognizer can re-emit the same fragment twice in a row. Surface it only once.
        val normalizedText = TranslationDeduper.normalize(trimmedText)
        val queueNowMs = System.currentTimeMillis()
        if (normalizedText.isNotEmpty() &&
            normalizedText == lastQueuedText &&
            queueNowMs - lastQueuedTextAtMs <= repeatSuppressWindowMs
        ) {
            if (BuildConfig.DEBUG) Log.d("TranslationEngine", "Skipped repeated ASR fragment: '$trimmedText'")
            return
        }
        lastQueuedText = normalizedText
        lastQueuedTextAtMs = queueNowMs

        val alreadyPending = _translatedPhrases.value.any { 
            it.originalText == trimmedText && it.translatedText == "Translating..." 
        }
        if (alreadyPending) return

        // The cloud model reports turn changes itself (`new_speaker` in its JSON), but the offline
        // NLLB engine cannot, so "Local ONNX" never produced a speaker marker. Fall back to the
        // local turn detector, and remember this utterance for the next comparison.
        val gapMs = if (lastUtteranceAtMs > 0L) queueNowMs - lastUtteranceAtMs else 0L
        val localTurnChange = isSpeakerChangeEnabled &&
            speakerTurnDetector.isNewTurn(lastUtteranceText.ifEmpty { null }, gapMs)
        val isTurnChange = speakerChanged || localTurnChange
        lastUtteranceText = trimmedText
        lastUtteranceAtMs = queueNowMs
        if (localTurnChange && BuildConfig.DEBUG) {
            Log.d("TranslationEngine", "Local turn change after ${gapMs}ms: '$trimmedText'")
        }

        // Same language on both sides needs no model at all. This used to run the full NLLB decode
        // (and the cloud prompt) for an en->en pair, which cost ~1 s per phrase and could rewrite the
        // text - the classic "nothing appears for a while, then everything lands at once".
        if (TranslationPromptBuilder.isSameLanguage(sourceLang, targetLang)) {
            _translatedPhrases.value = _translatedPhrases.value + TranslatedPhrase(
                trimmedText, trimmedText, "high", isSpeakerChange = isTurnChange
            )
            return
        }

        val isOffline = isOfflineModel(model)
        if (isOffline) {
            val cacheKey = "${model.lowercase()}|${sourceLang.lowercase()}|${targetLang.lowercase()}|$trimmedText"
            val cachedResult = localTranslationCache[cacheKey]
            if (cachedResult != null) {
                _translatedPhrases.value = _translatedPhrases.value + TranslatedPhrase(
                    trimmedText, cachedResult, "high", isSpeakerChange = isTurnChange
                )
                return
            }
        }

        val nowMs = System.currentTimeMillis()
        val timingTag = if (isTurnChange) {
            "[new speaker]"
        } else {
            TranslationPromptBuilder.computeTimingTag(lastQueuedTimestampMs, nowMs)
        }
        lastQueuedTimestampMs = nowMs

        val phrase = TranslatedPhrase(trimmedText, "Translating...", "low", isSpeakerChange = isTurnChange, isFinal = false)
        _translatedPhrases.value = _translatedPhrases.value + phrase

        val gen = clearGeneration.get()
        scope.launch {
            translationQueue.send(TranslationRequest(trimmedText, phrase.id, sourceLang, targetLang, timingTag, gen))
        }
    }

    /**
     * One-shot translation that returns the translated string directly without appending to
     * [translatedPhrases] (used by Walkie Talkie tap-to-flip to re-translate a single bubble in place).
     */
    suspend fun translateOneShot(text: String, sourceLang: String, targetLang: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        if (TranslationPromptBuilder.isSameLanguage(sourceLang, targetLang)) return trimmed

        val activeModel = model
        val cacheKey = "${activeModel.lowercase()}|${sourceLang.lowercase()}|${targetLang.lowercase()}|$trimmed"
        if (isOfflineModel(activeModel)) {
            localTranslationCache[cacheKey]?.let { return it }
        }

        return when {
            isGoogleOfflineModel(activeModel) -> {
                when (val result = mlKitManager.translateOffline(trimmed, sourceLang, targetLang)) {
                    is MlKitTranslateResult.Success -> {
                        localTranslationCache[cacheKey] = result.translatedText
                        result.translatedText
                    }
                    else -> null
                }
            }
            isLocalOnnxModel(activeModel) -> {
                if (localTranslator == null) {
                    val ready = withTimeoutOrNull(12_000L) {
                        suspendCancellableCoroutine<Boolean> { cont ->
                            ensureLocalTranslatorInitialized {
                                if (cont.isActive) cont.resume(localTranslator != null)
                            }
                        }
                    } ?: false
                    if (!ready) return null
                }
                val result = withTimeoutOrNull(15_000L) {
                    suspendCancellableCoroutine<String?> { cont ->
                        var resumed = false
                        fun done(value: String?) {
                            if (!resumed && cont.isActive) {
                                resumed = true
                                cont.resume(value)
                            }
                        }
                        localTranslator?.translate(
                            trimmed,
                            CustomLocale(NllbMapping.getCode(sourceLang)),
                            CustomLocale(NllbMapping.getCode(targetLang)),
                            object : Translator.TranslateListener {
                                override fun onTranslatedText(
                                    textToTranslate: String,
                                    translatedText: String,
                                    isFinal: Boolean
                                ) {
                                    if (isFinal) {
                                        val cleaned = sanitizeLocalRepetition(translatedText)
                                        localTranslationCache[cacheKey] = cleaned
                                        done(cleaned)
                                    }
                                }
                                override fun onFailure(reasons: IntArray, value: Long) = done(null)
                            }
                        ) ?: done(null)
                    }
                }
                result
            }
            else -> {
                val activeApiKey = if (TranslationProvider.isDeepSeekModel(activeModel)) deepSeekApiKey else apiKey
                val req = TranslationRequest(
                    originalText = trimmed,
                    phraseId = System.nanoTime(),
                    sourceLang = sourceLang,
                    targetLang = targetLang,
                    timingTag = "",
                    generation = clearGeneration.get()
                )
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    runCatching { executeCloudHttp(req, activeModel, activeApiKey, emptyList()) }
                        .getOrNull()?.translatedText
                }
            }
        }
    }

    private suspend fun processTranslation(request: TranslationRequest) {
        when {
            isLocalOnnxModel(model) -> processLocalTranslation(request)
            isGoogleOfflineModel(model) -> processMlKitTranslation(request)
            else -> processCloudTranslation(request)
        }
    }

    suspend fun checkGoogleOfflineReadiness(sourceLang: String, targetLang: String): String? {
        return when (val result = mlKitManager.checkPairReadiness(sourceLang, targetLang)) {
            is MlKitTranslateResult.MissingLanguagePacks -> result.message
            is MlKitTranslateResult.UnsupportedLanguage -> result.message
            is MlKitTranslateResult.Failure -> result.message
            else -> null
        }
    }

    private suspend fun processMlKitTranslation(request: TranslationRequest) {
        if (request.generation != clearGeneration.get()) return
        val activeModel = model
        when (val result = mlKitManager.translateOffline(request.originalText, request.sourceLang, request.targetLang)) {
            is MlKitTranslateResult.Success -> {
                if (request.generation != clearGeneration.get()) return
                if (_apiError.value != null) _apiError.value = null
                val translatedText = result.translatedText
                val cacheKey = "${activeModel.lowercase()}|${request.sourceLang.lowercase()}|${request.targetLang.lowercase()}|${request.originalText}"
                localTranslationCache[cacheKey] = translatedText
                _translatedPhrases.value = _translatedPhrases.value.map { phrase ->
                    if (phrase.id == request.phraseId) {
                        phrase.copy(translatedText = translatedText, confidence = "high", isFinal = true)
                    } else phrase
                }
                synchronized(contextLock) {
                    contextBuffer.add(ContextTurn(request.timingTag, request.originalText, translatedText))
                    if (contextBuffer.size > maxContextSize) contextBuffer.removeAt(0)
                }
                if (BuildConfig.DEBUG) Log.d("TranslationEngine", "ML Kit Offline OK [${request.sourceLang}->${request.targetLang}]: '${request.originalText}' => '$translatedText'")
            }
            is MlKitTranslateResult.MissingLanguagePacks -> {
                Log.w("TranslationEngine", result.message)
                _apiError.value = result.message
                removePendingPhrase(request.phraseId)
            }
            is MlKitTranslateResult.UnsupportedLanguage -> {
                Log.w("TranslationEngine", result.message)
                _apiError.value = result.message
                removePendingPhrase(request.phraseId)
            }
            is MlKitTranslateResult.Failure -> {
                Log.e("TranslationEngine", result.message)
                _apiError.value = result.message
                removePendingPhrase(request.phraseId)
            }
        }
    }

    private suspend fun processLocalTranslation(request: TranslationRequest) {
        if (localTranslator == null) {
            ensureLocalTranslatorInitialized {
                scope.launch { translationQueue.send(request) }
            }
            return
        }

        // Await completion so the FIFO translationQueue never fires overlapping local NLLB calls
        val finished = withTimeoutOrNull(15_000L) {
            suspendCancellableCoroutine<Unit> { cont ->
                var resumed = false
                fun finish() {
                    if (!resumed && cont.isActive) {
                        resumed = true
                        cont.resume(Unit)
                    }
                }

                localTranslator?.translate(
                    request.originalText,
                    CustomLocale(NllbMapping.getCode(request.sourceLang)),
                    CustomLocale(NllbMapping.getCode(request.targetLang)),
                    object : Translator.TranslateListener {
                        override fun onTranslatedText(textToTranslate: String, translatedText: String, isFinal: Boolean) {
                            if (isFinal) {
                                val cleaned = sanitizeLocalRepetition(translatedText)
                                if (cleaned != translatedText) {
                                    Log.w(
                                        "TranslationEngine",
                                        "Collapsed repeated local translation (${translatedText.length} -> ${cleaned.length} chars)"
                                    )
                                }
                                val cacheKey = "${model.lowercase()}|${request.sourceLang.lowercase()}|${request.targetLang.lowercase()}|${request.originalText}"
                                localTranslationCache[cacheKey] = cleaned
                                _translatedPhrases.value = _translatedPhrases.value.map { phrase ->
                                    if (phrase.id == request.phraseId) {
                                        phrase.copy(translatedText = cleaned, confidence = "high", isFinal = true)
                                    } else phrase
                                }
                                synchronized(contextLock) {
                                    contextBuffer.add(ContextTurn(request.timingTag, request.originalText, cleaned))
                                    if (contextBuffer.size > maxContextSize) contextBuffer.removeAt(0)
                                }
                                finish()
                            } else if (translatedText.isNotBlank()) {
                                // NLLB emits the running hypothesis while it decodes. Showing it makes
                                // a local phrase fill in word by word instead of appearing (and only
                                // then the next one appearing) as a single block. Throttled so the
                                // Compose list is not recomposed on every token.
                                val now = System.currentTimeMillis()
                                if (now - lastLocalPartialAtMs >= localPartialThrottleMs) {
                                    lastLocalPartialAtMs = now
                                    _translatedPhrases.value = _translatedPhrases.value.map { phrase ->
                                        if (phrase.id == request.phraseId) {
                                            phrase.copy(translatedText = translatedText, isFinal = false)
                                        } else phrase
                                    }
                                }
                            }
                        }

                        override fun onFailure(reasons: IntArray, value: Long) {
                            Log.e("TranslationEngine", "Local translation failed: ${reasons.joinToString()}")
                            // Otherwise the row stays on "Translating..." forever.
                            removePendingPhrase(request.phraseId)
                            finish()
                        }
                    }
                ) ?: finish()
            }
        }
        if (finished == null) {
            Log.w("TranslationEngine", "Local translation timed out for phrase ${request.phraseId}")
            removePendingPhrase(request.phraseId)
        }
    }

    /**
     * Local NLLB occasionally gets stuck in a decoding loop and returns the same word/phrase dozens
     * of times. Keep at most two consecutive copies, and cap pathological output length.
     */
    internal fun sanitizeLocalRepetition(text: String, maxRepeats: Int = 2): String {
        val normalized = text.replace(Regex("\\s+"), " ").trim()
        if (normalized.isEmpty()) return normalized
        // Cap before the n-gram scan so a pathological local decode cannot stall the thread.
        val source = if (normalized.length > 20_000) normalized.take(20_000) else normalized

        // Scripts without spaces can repeat one whole unit; detect a string made only of 3+ copies.
        if (!source.contains(' ')) {
            for (unit in 1..minOf(40, source.length / 3)) {
                if (source.length % unit != 0) continue
                val first = source.substring(0, unit)
                if (source.chunked(unit).all { it == first }) {
                    return List(maxRepeats) { first }.joinToString("")
                }
            }
        }

        val tokens = source.split(' ')
        if (tokens.size < 3) return normalized
        val out = mutableListOf<String>()
        var i = 0
        while (i < tokens.size) {
            var handled = false
            val maxUnit = minOf(8, (tokens.size - i) / 2)
            for (unit in maxUnit downTo 1) {
                val phrase = tokens.subList(i, i + unit)
                var repeats = 1
                while (i + (repeats + 1) * unit <= tokens.size) {
                    val next = tokens.subList(i + repeats * unit, i + (repeats + 1) * unit)
                    if (!next.indices.all { phrase[it].equals(next[it], ignoreCase = true) }) break
                    repeats++
                }
                if (repeats > 1) {
                    repeat(minOf(repeats, maxRepeats)) { out.addAll(phrase) }
                    i += repeats * unit
                    handled = true
                    break
                }
            }
            if (!handled) {
                out.add(tokens[i])
                i++
            }
        }
        val collapsed = out.joinToString(" ")
        return if (collapsed.length > 4_000) {
            collapsed.take(4_000).substringBeforeLast(' ', collapsed.take(4_000)).ifBlank {
                collapsed.take(4_000)
            }
        } else {
            collapsed
        }
    }

    private suspend fun processCloudTranslation(request: TranslationRequest) {
        if (request.generation != clearGeneration.get()) return

        // Snapshot committed history + any earlier in-flight raw ASR chunks so parallel calls still share context
        val snapshotHistory: List<ContextTurn> = synchronized(contextLock) {
            val committed = contextBuffer.toList()
            val pending = inFlightRawTurns.map { (_, pair) ->
                ContextTurn(pair.first, pair.second, "(in progress)")
            }
            inFlightRawTurns.add(request.phraseId to (request.timingTag to request.originalText))
            (committed + pending).takeLast(maxContextSize)
        }
        val activeModel = model
        // Each provider has its own key; the model string decides which one this call needs.
        val activeApiKey = if (TranslationProvider.isDeepSeekModel(activeModel)) deepSeekApiKey else apiKey

        // Fire HTTP call immediately in parallel (up to 3 concurrent) and enqueue its Deferred for FIFO commit
        val deferred: Deferred<CloudTranslationOutcome?> = scope.async(Dispatchers.IO) {
            try {
                cloudConcurrency.withPermit {
                    if (request.generation != clearGeneration.get()) return@withPermit null
                    executeCloudHttp(request, activeModel, activeApiKey, snapshotHistory)
                }
            } catch (e: Exception) {
                Log.e("TranslationEngine", "Translation Error", e)
                null
            } finally {
                synchronized(contextLock) {
                    inFlightRawTurns.removeAll { it.first == request.phraseId }
                }
            }
        }
        pendingCloudCommits.send(deferred)
    }

    private fun executeCloudHttp(
        request: TranslationRequest,
        activeModel: String,
        activeApiKey: String,
        snapshotHistory: List<ContextTurn>
    ): CloudTranslationOutcome? {
        val provider = TranslationProvider.forModel(activeModel)
        if (activeApiKey.isBlank()) {
            Log.e("TranslationEngine", "${provider.displayName} API key is missing")
            _apiError.value = OpenAiErrorMessages.missingKey(provider)
            removePendingPhrase(request.phraseId)
            return null
        }

        val json = TranslationPromptBuilder.buildRequestJson(
            model = activeModel,
            sourceLang = request.sourceLang,
            targetLang = request.targetLang,
            originalText = request.originalText,
            timingTag = request.timingTag,
            contextHistory = snapshotHistory
        )

        val httpRequest = Request.Builder()
            .url(provider.endpoint)
            .addHeader("Authorization", "Bearer $activeApiKey")
            .post(json.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(httpRequest).execute().use { response ->
            val body = response.body?.string() ?: return null
            if (!response.isSuccessful) {
                Log.e("TranslationEngine", "${provider.displayName} HTTP ${response.code}: $body")
                _apiError.value = OpenAiErrorMessages.forStatus(response.code, body, provider)
                removePendingPhrase(request.phraseId)
                return null
            }
            if (_apiError.value != null) _apiError.value = null
            val result = JSONObject(body)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
            val parsed = JSONObject(result)

            val translatedText = parsed.optString("translation", "").trim()
            if (translatedText.isEmpty()) return null
            val confidence = parsed.optString("confidence", "medium")
            val newSpeaker = parsed.optBoolean("new_speaker", false)
            val rawCorrection = parsed.optString("correction", "").trim()
            val correction = if (rawCorrection.isNotEmpty() && !rawCorrection.equals("null", ignoreCase = true)) {
                if (rawCorrection.endsWith("(corrected)")) rawCorrection else "$rawCorrection (corrected)"
            } else ""

            if (BuildConfig.DEBUG) Log.d("TranslationEngine", "Cloud OK [$activeModel ${request.sourceLang}->${request.targetLang} ${request.timingTag} conf=$confidence newSpk=$newSpeaker]: '${request.originalText}' => '$translatedText'")
            return CloudTranslationOutcome(request, translatedText, confidence, correction, newSpeaker)
        }
    }

    private fun removePendingPhrase(phraseId: Long) {
        _translatedPhrases.value = _translatedPhrases.value.filterNot {
            it.id == phraseId && it.translatedText == "Translating..."
        }
    }

    private fun commitCloudOutcome(outcome: CloudTranslationOutcome) {
        if (outcome.request.generation != clearGeneration.get()) return
        val request = outcome.request
        val translatedText = outcome.translatedText
        val confidence = outcome.confidence
        val cleanCorrection = outcome.correction.replace("(corrected)", "", ignoreCase = true).trim()
        val correction = if (cleanCorrection.length >= 2) outcome.correction.trim() else ""

        val currentList = _translatedPhrases.value
        val targetIdx = currentList.indexOfFirst { it.id == request.phraseId }
        if (targetIdx < 0) return

        // Short chunks arrive back to back, and the model likes to restate the line above before
        // translating the new fragment. Strip that overlap so the same sentence never renders twice.
        //
        // Commits are no longer strictly ordered (a slow request must not hold back faster ones), so
        // the row above may still be "Translating...". dedupeForDisplay handles an empty previous line
        // by returning the text unchanged, and the correction below is skipped in that case - the
        // previous line's own response is the better source for it.
        val previousRow = currentList.getOrNull(targetIdx - 1)
        val previousIsPending = previousRow?.translatedText == "Translating..."
        val previousTranslation = previousRow
            ?.translatedText
            ?.takeUnless { it == "Translating..." }
            .orEmpty()
        val dedupedTranslation = TranslationDeduper.dedupeForDisplay(previousTranslation, translatedText)
        if (dedupedTranslation == null) {
            if (BuildConfig.DEBUG) Log.d("TranslationEngine", "Dropped echo translation of previous line: '${request.originalText}'")
            _translatedPhrases.value = currentList.filterIndexed { index, _ -> index != targetIdx }
            return
        }

        val isFirstPhrase = (targetIdx == 0)
        val speakerChanged = !isFirstPhrase && isSpeakerChangeEnabled && (outcome.newSpeaker || currentList[targetIdx].isSpeakerChange)

        _translatedPhrases.value = currentList.mapIndexed { index, phrase ->
            when {
                index == targetIdx ->
                    phrase.copy(
                        translatedText = dedupedTranslation,
                        confidence = confidence,
                        isSpeakerChange = speakerChanged,
                        isFinal = true
                    )

                // Apply the correction to the line immediately preceding THIS request, but only once
                // that line has its own translation: writing a correction over a row that is still
                // "Translating..." would be overwritten (or shown) out of order.
                correction.isNotEmpty() && !previousIsPending && index == targetIdx - 1 ->
                    phrase.copy(translatedText = correction)

                else -> phrase
            }
        }

        synchronized(contextLock) {
            if (correction.isNotEmpty() && contextBuffer.isNotEmpty()) {
                val lastIdx = contextBuffer.lastIndex
                contextBuffer[lastIdx] = contextBuffer[lastIdx].copy(translated = cleanCorrection)
            }
            val effectiveTag = if (speakerChanged) "[new speaker]" else request.timingTag
            contextBuffer.add(ContextTurn(effectiveTag, request.originalText, dedupedTranslation))
            if (contextBuffer.size > maxContextSize) contextBuffer.removeAt(0)
        }
    }

    fun clear() {
        clearGeneration.incrementAndGet()
        _translatedPhrases.value = emptyList()
        _apiError.value = null
        synchronized(contextLock) {
            contextBuffer.clear()
            inFlightRawTurns.clear()
        }
        localTranslationCache.clear()
        lastQueuedTimestampMs = 0L
        lastUtteranceText = ""
    }

    /**
     * Releases the local NLLB sessions (hundreds of MB of ONNX memory) and the shared tokenizer.
     * Safe to call more than once; a later [ensureLocalTranslatorInitialized] rebuilds them.
     */
    fun release() {
        runCatching { localTranslator?.close() }
        localTranslator = null
        isLocalTranslatorInitializing = false
        synchronized(contextLock) {
            contextBuffer.clear()
            inFlightRawTurns.clear()
        }
        localTranslationCache.clear()
    }
}

data class ContextTurn(
    val timingTag: String,
    val raw: String,
    val translated: String
)

/**
 * Pure, JVM unit-testable prompt & request builder for context-aware, ASR-error-resilient translation.
 */
object TranslationPromptBuilder {

    const val SPEAKER_PAUSE_THRESHOLD_MS = 3500L

    private val languageNames = mapOf(
        "ar" to "Arabic", "bn" to "Bengali", "my" to "Burmese", "zh" to "Chinese",
        "cs" to "Czech", "da" to "Danish", "nl" to "Dutch", "en" to "English",
        "fi" to "Finnish", "fr" to "French", "de" to "German", "el" to "Greek",
        "gu" to "Gujarati", "he" to "Hebrew", "hi" to "Hindi", "hu" to "Hungarian",
        "id" to "Indonesian", "it" to "Italian", "ja" to "Japanese", "jp" to "Japanese",
        "kn" to "Kannada", "km" to "Khmer", "ko" to "Korean", "lo" to "Lao",
        "ms" to "Malay", "ml" to "Malayalam", "mr" to "Marathi", "ne" to "Nepali",
        "no" to "Norwegian", "pa" to "Punjabi", "pl" to "Polish", "pt" to "Portuguese",
        "ro" to "Romanian", "ru" to "Russian", "es" to "Spanish", "sv" to "Swedish",
        "tl" to "Tagalog", "ta" to "Tamil", "te" to "Telugu", "th" to "Thai",
        "tr" to "Turkish", "uk" to "Ukrainian", "ur" to "Urdu", "vi" to "Vietnamese",
        // Common ISO 639 aliases the ML Kit / Android language pickers hand us.
        "iw" to "Hebrew", "in" to "Indonesian", "nb" to "Norwegian", "nn" to "Norwegian",
        "fil" to "Tagalog"
    )

    /** Reverse lookup so a full language NAME wins over its two-letter prefix. */
    private val languageNamesByFullName: Map<String, String> =
        languageNames.values.associateBy { it.lowercase() } + mapOf(
            // Names that are not one of the canonical values above but are still sent by the pickers.
            "filipino" to "Tagalog"
        )

    /**
     * Resolves a code or a full language name.
     *
     * The old implementation only looked at the first two characters, so a full name silently
     * became whatever language shared its prefix: Tagalog -> Tamil (ta), Filipino -> Finnish (fi),
     * Estonian -> Spanish (es), Armenian -> Arabic (ar), Pashto -> Punjabi (pa).
     */
    fun resolveLanguageName(codeOrName: String): String {
        val trimmed = codeOrName.trim()
        if (trimmed.isEmpty()) return "English"
        // Strip a region suffix first so "en-US" is looked up as "en" and "zh-Hans" as "zh".
        val base = trimmed.substringBefore('-').lowercase()
        languageNamesByFullName[base]?.let { return it }
        languageNames[base]?.let { return it }
        // Anything longer than a 3-letter code is a full name we simply do not translate; returning
        // it unchanged is what stops Estonian/Armenian/Pashto from becoming Spanish/Arabic/Punjabi.
        if (base.length > 3) return trimmed
        return languageNames[base.take(2)] ?: trimmed
    }

    fun isSameLanguage(sourceLang: String, targetLang: String): Boolean {
        return resolveLanguageName(sourceLang).equals(resolveLanguageName(targetLang), ignoreCase = true)
    }

    fun computeTimingTag(previousTimestampMs: Long, currentTimestampMs: Long): String {
        if (previousTimestampMs <= 0L) return "[start]"
        val gapMs = (currentTimestampMs - previousTimestampMs).coerceAtLeast(0L)
        return if (gapMs < SPEAKER_PAUSE_THRESHOLD_MS) {
            "[cont]"
        } else {
            val sec = gapMs / 1000.0
            String.format(java.util.Locale.US, "[pause %.1fs]", sec)
        }
    }

    fun buildSystemPrompt(sourceLang: String, targetLang: String): String {
        val srcName = resolveLanguageName(sourceLang)
        val tgtName = resolveLanguageName(targetLang)
        return if (srcName.equals(tgtName, ignoreCase = true)) {
            """
            Live ASR cleanup ($tgtName). Noisy chunks may be mid-sentence; multiple speakers may talk.
            Tags: [cont]=same; [pause]=pause; [new speaker]=switch.
            Rules:
            1. Restore natural $tgtName. Never start with "...".
            2. NEVER finish or predict unspoken words at the end of a fragment.
            3. Fix high-probability phonetic/contextual mishearings using history. Set "correction" to fixed LAST line + " (corrected)" only if clearly wrong; else "".
            4. Set "new_speaker":true ONLY if context strongly shows a different person replied/started; else false.
            JSON: {"translation":"...","confidence":"high|medium|low","correction":"","new_speaker":false}
            """.trimIndent()
        } else {
            val thaiHint = if (srcName.equals("Thai", ignoreCase = true)) {
                "Thai: idioms by meaning; \u0E22\u0E32\u0E22/\u0E1E\u0E35\u0E48/\u0E19\u0E49\u0E2D\u0E07+name is casual (not Grandma); decode loanwords; keep names; split 2-speaker bursts with \" / \".\n"
            } else {
                ""
            }
            """
            Live interpreter ($srcName -> $tgtName), noisy ASR (tonal/phonetic errors, loanwords, dropped subjects).
            Tags: [cont]=same; [pause]=pause; [new speaker]=switch.
            Rules:
            1. Translate idiomatically into conversational $tgtName. Never start with "...".
            2. Repair ASR typos/loanwords from context; infer pronouns & questions; never invent endings.
            3. Set "correction" to fixed LAST line + " (corrected)" if clearly wrong; else "".
            4. Set "new_speaker":true on reply/turn switch (Q&A, yes/thanks, politeness flip, or [pause] topic shift); else false.
            ${thaiHint}JSON: {"translation":"...","confidence":"high|medium|low","correction":"","new_speaker":false}
            """.trimIndent()
        }
    }

    fun formatContextHistory(contextHistory: List<ContextTurn>): String {
        if (contextHistory.isEmpty()) return "Start of conversation."
        return contextHistory.joinToString("\n") { turn -> "${turn.timingTag} ${turn.raw} => ${turn.translated}" }
    }

    fun buildRequestJson(
        model: String,
        sourceLang: String,
        targetLang: String,
        originalText: String,
        timingTag: String = "[start]",
        contextHistory: List<ContextTurn> = emptyList()
    ): JSONObject {
        val systemPrompt = buildSystemPrompt(sourceLang, targetLang)
        val contextText = formatContextHistory(contextHistory)
        val userContent = "History:\n$contextText\n\nCurrent ASR $timingTag: $originalText\n" +
            "Translate only the Current ASR line; do not repeat or continue History."
        val isGpt5 = model.startsWith("gpt-5", ignoreCase = true)
        return JSONObject()
            .put("model", model)
            .apply {
                if (isGpt5) {
                    put("max_completion_tokens", 250)
                    put("reasoning_effort", "minimal")
                } else {
                    put("temperature", 0.2)
                    put("max_tokens", 200)
                }
            }
            .put("response_format", JSONObject().put("type", "json_object"))
            .put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
                put(JSONObject().put("role", "user").put("content", userContent))
            })
    }
}

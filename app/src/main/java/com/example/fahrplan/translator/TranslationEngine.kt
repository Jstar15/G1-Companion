package com.example.fahrplan.translator

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import com.example.fahrplan.utils.SafeProxySelector
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class TranslatedPhrase(
    val originalText: String,
    val translatedText: String,
    val confidence: String,
    val id: Long = System.nanoTime()
)

class TranslationEngine(
    var apiKey: String,
    private val scope: CoroutineScope,
    private val context: Context
) {
    private val _isLocalInitializing = MutableStateFlow(false)
    val isLocalInitializing = _isLocalInitializing.asStateFlow()

    var model: String = "gpt-4o-mini"
        set(value) {
            if (field != value) {
                field = value
                if (value.startsWith("Local", ignoreCase = true)) {
                    ensureLocalTranslatorInitialized()
                }
            }
        }

    private var localTranslator: Translator? = null
    private var isLocalTranslatorInitializing = false

    private val client = OkHttpClient.Builder()
        .proxySelector(SafeProxySelector())
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    // Increased context for better natural English
    private val contextBuffer = mutableListOf<String>()
    private val maxContextSize = 10
    
    private val translationCache = mutableMapOf<String, String>()

    private val _translatedPhrases = MutableStateFlow<List<TranslatedPhrase>>(emptyList())
    val translatedPhrases = _translatedPhrases.asStateFlow()

    private val translationQueue = Channel<TranslationRequest>(Channel.UNLIMITED)

    private data class TranslationRequest(
        val originalText: String,
        val phraseId: Long,
        val sourceLang: String,
        val targetLang: String
    )

    init {
        if (model.startsWith("Local", ignoreCase = true)) {
            ensureLocalTranslatorInitialized()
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

    fun queueTranslation(text: String, sourceLang: String, targetLang: String) {
        val trimmedText = text.trim()
        if (trimmedText.isEmpty()) return

        val alreadyPending = _translatedPhrases.value.any { 
            it.originalText == trimmedText && it.translatedText == "Translating..." 
        }
        if (alreadyPending) return

        val cachedResult = translationCache[trimmedText]
        if (cachedResult != null) {
            _translatedPhrases.value = _translatedPhrases.value + TranslatedPhrase(trimmedText, cachedResult, "high")
            return
        }

        val phrase = TranslatedPhrase(trimmedText, "Translating...", "low")
        _translatedPhrases.value = _translatedPhrases.value + phrase
        
        scope.launch {
            translationQueue.send(TranslationRequest(trimmedText, phrase.id, sourceLang, targetLang))
        }
    }

    private suspend fun processTranslation(request: TranslationRequest) {
        if (model.startsWith("Local", ignoreCase = true)) {
            processLocalTranslation(request)
        } else {
            processCloudTranslation(request)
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
        withTimeoutOrNull(15_000L) {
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
                                translationCache[request.originalText] = translatedText
                                _translatedPhrases.value = _translatedPhrases.value.map { phrase ->
                                    if (phrase.id == request.phraseId) {
                                        phrase.copy(translatedText = translatedText, confidence = "high")
                                    } else phrase
                                }
                                contextBuffer.add("${request.originalText} -> $translatedText")
                                if (contextBuffer.size > maxContextSize) contextBuffer.removeAt(0)
                                finish()
                            }
                        }

                        override fun onFailure(reasons: IntArray, value: Long) {
                            Log.e("TranslationEngine", "Local translation failed: ${reasons.joinToString()}")
                            finish()
                        }
                    }
                ) ?: finish()
            }
        }
    }

    private suspend fun processCloudTranslation(request: TranslationRequest) {
        try {
            val contextText = if (contextBuffer.isEmpty()) "Start of conversation." 
                             else contextBuffer.joinToString("\n")

            val systemPrompt = """
                You are a professional, context-aware live interpreter. 
                Translate speech from ${request.sourceLang} to ${request.targetLang}.
                
                GOALS:
                1. Provide natural, conversational English. Avoid literal translations that sound robotic.
                2. Use the provided context to resolve ambiguities (who is speaking, what are they talking about).
                3. If the current input makes you realize the PREVIOUS translation was wrong, provide a corrected version.

                JSON RESPONSE FORMAT:
                {
                  "translation": "Natural English for the current chunk",
                  "confidence": "high/medium/low",
                  "correction": "Optional: Updated version of the LAST phrase only if it was wrong. Append ' (corrected)' to it."
                }
            """.trimIndent()

            val json = JSONObject()
                .put("model", model)
                .put("response_format", JSONObject().put("type", "json_object"))
                .put("messages", JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemPrompt))
                    put(JSONObject().put("role", "user").put("content", "Conversation History:\n$contextText\n\nCurrent input to translate: ${request.originalText}"))
                })

            val httpRequest = Request.Builder()
                .url("https://api.openai.com/v1/chat/completions")
                .addHeader("Authorization", "Bearer $apiKey")
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .build()

            client.newCall(httpRequest).execute().use { response ->
                val body = response.body?.string() ?: return
                val result = JSONObject(body).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
                val parsed = JSONObject(result)

                val translatedText = parsed.getString("translation")
                val confidence = parsed.optString("confidence", "medium")
                val correction = parsed.optString("correction", "")

                translationCache[request.originalText] = translatedText

                _translatedPhrases.value = _translatedPhrases.value.mapIndexed { index, phrase ->
                    when {
                        // Update current phrase
                        phrase.id == request.phraseId -> 
                            phrase.copy(translatedText = translatedText, confidence = confidence)
                        
                        // Apply correction to the PREVIOUS phrase if provided
                        correction.isNotEmpty() && index == _translatedPhrases.value.size - 2 ->
                            phrase.copy(translatedText = correction)
                            
                        else -> phrase
                    }
                }

                contextBuffer.add("${request.originalText} -> $translatedText")
                if (contextBuffer.size > maxContextSize) contextBuffer.removeAt(0)
            }
        } catch (e: Exception) { Log.e("TranslationEngine", "Translation Error", e) }
    }

    fun clear() {
        _translatedPhrases.value = emptyList()
        contextBuffer.clear()
        translationCache.clear()
    }
}

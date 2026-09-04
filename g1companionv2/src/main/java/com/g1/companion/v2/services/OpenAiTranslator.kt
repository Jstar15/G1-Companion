package com.g1.companion.v2.services

import com.g1.companion.v2.interfaces.TranslatorService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class OpenAiTranslator(
    private val apiKey: String,
    private val model: String = "gpt-4o-mini"
) : TranslatorService {

    private val client = OkHttpClient()

    override suspend fun translate(
        text: String,
        sourceLang: String,
        targetLang: String,
        contextHistory: List<String>
    ): Result<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() || apiKey == "KEY_NOT_FOUND") {
            return@withContext Result.failure(IllegalStateException("OpenAI API key missing"))
        }

        try {
            val systemPrompt = "You are an expert real-time interpreter translating from $sourceLang to $targetLang. Translate accurately and concisely suitable for smart glasses display. Return ONLY the translated sentence."
            
            val messagesArray = JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                for (hist in contextHistory) {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", hist)
                    })
                }
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", text)
                })
            }

            val requestJson = JSONObject().apply {
                put("model", model)
                put("messages", messagesArray)
                put("temperature", 0.3)
            }

            val mediaType = "application/json; charset=utf-8".toMediaType()
            val requestBody = requestJson.toString().toRequestBody(mediaType)

            val request = Request.Builder()
                .url("https://api.openai.com/v1/chat/completions")
                .addHeader("Authorization", "Bearer $apiKey")
                .post(requestBody)
                .build()

            client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val json = JSONObject(bodyStr)
                    val choices = json.optJSONArray("choices")
                    val translated = choices?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.optString("content", "")
                        ?.trim().orEmpty()
                    Result.success(translated)
                } else {
                    Result.failure(Exception("OpenAI API error ${response.code}: $bodyStr"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

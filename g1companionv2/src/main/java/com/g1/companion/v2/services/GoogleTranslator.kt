package com.g1.companion.v2.services

import com.g1.companion.v2.interfaces.TranslatorService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.net.URLEncoder

class GoogleTranslator : TranslatorService {

    private val client = OkHttpClient()

    override suspend fun translate(
        text: String,
        sourceLang: String,
        targetLang: String,
        contextHistory: List<String>
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val encodedText = URLEncoder.encode(text, "UTF-8")
            val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sourceLang&tl=$targetLang&dt=t&q=$encodedText"

            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val jsonArray = JSONArray(bodyStr)
                    val sentences = jsonArray.optJSONArray(0)
                    val sb = StringBuilder()
                    if (sentences != null) {
                        for (i in 0 until sentences.length()) {
                            val item = sentences.optJSONArray(i)
                            if (item != null && !item.isNull(0)) {
                                sb.append(item.getString(0))
                            }
                        }
                    }
                    Result.success(sb.toString().trim())
                } else {
                    Result.failure(Exception("Google Translator HTTP ${response.code}"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

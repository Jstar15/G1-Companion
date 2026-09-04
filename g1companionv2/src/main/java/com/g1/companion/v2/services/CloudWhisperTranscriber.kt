package com.g1.companion.v2.services

import com.g1.companion.v2.dto.Speech
import com.g1.companion.v2.interfaces.TranscriberService
import com.g1.companion.v2.utils.WavWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import org.json.JSONObject
import java.io.File

class CloudWhisperTranscriber(
    private val apiKey: String
) : TranscriberService {

    private val client = OkHttpClient()

    override suspend fun transcribe(
        pcmBytes: ByteArray,
        sampleRate: Int,
        languageCode: String
    ): Result<Speech> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() || apiKey == "KEY_NOT_FOUND") {
            return@withContext Result.failure(IllegalStateException("OpenAI API key missing"))
        }

        val tempPcm = File.createTempFile("whisper_input", ".pcm")
        val tempWav = File.createTempFile("whisper_input", ".wav")
        try {
            tempPcm.writeBytes(pcmBytes)
            WavWriter.writeWavHeader(tempPcm, tempWav, sampleRate)

            val requestBody = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("model", "whisper-1")
                .addFormDataPart("language", languageCode)
                .addFormDataPart(
                    "file",
                    "speech.wav",
                    RequestBody.create("audio/wav".toMediaTypeOrNull(), tempWav)
                )
                .build()

            val request = Request.Builder()
                .url("https://api.openai.com/v1/audio/transcriptions")
                .addHeader("Authorization", "Bearer $apiKey")
                .post(requestBody)
                .build()

            client.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val json = JSONObject(bodyStr)
                    val text = json.optString("text", "").trim()
                    Result.success(Speech(text = text))
                } else {
                    Result.failure(Exception("Whisper API error ${response.code}: $bodyStr"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching {
                tempPcm.delete()
                tempWav.delete()
            }
        }
    }
}

package com.g1.companion.v2.services

import com.g1.companion.v2.dto.Speech
import com.g1.companion.v2.interfaces.TranscriberService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class GoogleSpeechTranscriber : TranscriberService {

    override suspend fun transcribe(
        pcmBytes: ByteArray,
        sampleRate: Int,
        languageCode: String
    ): Result<Speech> = withContext(Dispatchers.IO) {
        // Placeholder for Google Cloud Speech-To-Text API endpoint integration
        val mockText = "Google Speech STT result for segment."
        Result.success(Speech(text = mockText))
    }
}

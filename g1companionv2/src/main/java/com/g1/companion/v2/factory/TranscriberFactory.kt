package com.g1.companion.v2.factory

import android.content.Context
import com.g1.companion.v2.config.AppConfiguration
import com.g1.companion.v2.dto.Speech
import com.g1.companion.v2.enums.TranscriptionModel
import com.g1.companion.v2.interfaces.TranscriberService
import com.g1.companion.v2.services.CloudWhisperTranscriber
import com.g1.companion.v2.services.GoogleSpeechTranscriber
import com.g1.companion.v2.services.NativeSpeechTranscriber
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

object TranscriberFactory {

    fun create(
        config: AppConfiguration,
        context: Context,
        scope: CoroutineScope = CoroutineScope(Dispatchers.Main)
    ): TranscriberService {
        return when (config.transcriptionService) {
            TranscriptionModel.CLOUD_WHISPER -> CloudWhisperTranscriber(config.openAiApiKey)
            TranscriptionModel.GOOGLE_ONLINE -> GoogleSpeechTranscriber()
            TranscriptionModel.NATIVE_SPEECH -> NativeSpeechTranscriber(context, scope)
            TranscriptionModel.MOCK -> MockTranscriberService()
        }
    }
}

class MockTranscriberService : TranscriberService {
    override suspend fun transcribe(
        pcmBytes: ByteArray,
        sampleRate: Int,
        languageCode: String
    ): Result<Speech> {
        val sampleText = "This is a live mock transcription test statement."
        return Result.success(Speech(text = sampleText))
    }
}

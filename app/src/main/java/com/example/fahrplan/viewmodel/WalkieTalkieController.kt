package com.example.fahrplan.viewmodel

import android.content.Context
import android.media.AudioRecord
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.fahrplan.controller.MicLoopbackController
import com.example.fahrplan.repository.G1Repository
import com.example.fahrplan.cpp.Cpp
import com.example.fahrplan.transcribe.CloudWhisperTranscriber
import com.example.fahrplan.transcribe.NativeSpeechTranscriber
import com.example.fahrplan.transcribe.SherpaZipformerThaiTranscriber
import com.example.fahrplan.transcribe.TranscriberEngine
import com.example.fahrplan.translator.TranslationEngine
import com.example.fahrplan.utils.AudioCapturePipeline
import com.example.fahrplan.download.ZipformerModelSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Two independent live-translation channels.
 *
 * Each side owns its own capture, transcriber and translation engine, so Person A and Person B can
 * use different speech/translation models and listen simultaneously. The supported independent
 * capture pair is Glasses (BLE LC3) + Phone (AudioRecord); two phone/BT captures are rejected by
 * most devices, so that combination reports an error instead of pretending to work.
 */
class WalkieTalkieController(
    private val appContext: Context,
    private val settings: SettingsViewModel,
    private val repository: G1Repository,
    private val scope: CoroutineScope
) {
    data class Side(
        val id: Int,
        val name: String,
        val languageCode: String,
        val mic: MicLoopbackController.AudioSource,
        val asrModel: String,
        val translationModel: String
    )

    data class Message(
        val id: Long,
        val side: Int,
        val original: String,
        val translated: String,
        val languageCode: String
    )

    private class Channel(
        val side: Side,
        val transcriber: TranscriberEngine,
        val translation: TranslationEngine,
        var job: Job? = null,
        var translationJob: Job? = null,
        var record: AudioRecord? = null,
        var decoder: Long = 0L
    )

    private val prefs = appContext.getSharedPreferences("walkie_settings", Context.MODE_PRIVATE)

    var sideA by mutableStateOf(loadSide(0, "en", MicLoopbackController.AudioSource.GLASSES))
        private set
    var sideB by mutableStateOf(loadSide(1, "th", MicLoopbackController.AudioSource.PHONE))
        private set

    val sides: List<Side> get() = listOf(sideA, sideB)

    var messages by mutableStateOf<List<Message>>(emptyList())
        private set

    var isListening by mutableStateOf(false)
        private set

    var status by mutableStateOf("Start when both people are ready")
        private set

    var partialTranscript by mutableStateOf("")
        private set

    private val channels = mutableListOf<Channel>()
    private val seenKeys = mutableSetOf<String>()

    private fun loadSide(id: Int, defaultLang: String, defaultMic: MicLoopbackController.AudioSource): Side {
        val name = if (id == 0) "Person A" else "Person B"
        val lang = prefs.getString("side_${id}_lang", defaultLang) ?: defaultLang
        val micName = prefs.getString("side_${id}_mic", defaultMic.name) ?: defaultMic.name
        val mic = MicLoopbackController.AudioSource.entries.firstOrNull { it.name == micName } ?: defaultMic
        val asr = prefs.getString("side_${id}_asr", defaultAsr(defaultLang)) ?: defaultAsr(defaultLang)
        val tr = prefs.getString("side_${id}_translate", "Local ONNX") ?: "Local ONNX"
        return Side(id, name, lang, mic, asr, tr)
    }

    private fun defaultAsr(language: String): String =
        if (language == "th") SettingsViewModel.MODEL_OFFLINE_THAI_ZIPFORMER else "Native (Android)"

    fun setLanguage(id: Int, code: String) {
        if (id == 0) sideA = sideA.copy(languageCode = code) else sideB = sideB.copy(languageCode = code)
        prefs.edit().putString("side_${id}_lang", code).apply()
    }

    fun setMic(id: Int, source: MicLoopbackController.AudioSource) {
        if (id == 0) sideA = sideA.copy(mic = source) else sideB = sideB.copy(mic = source)
        prefs.edit().putString("side_${id}_mic", source.name).apply()
    }

    fun setAsrModel(id: Int, model: String) {
        if (id == 0) sideA = sideA.copy(asrModel = model) else sideB = sideB.copy(asrModel = model)
        prefs.edit().putString("side_${id}_asr", model).apply()
    }

    fun setTranslationModel(id: Int, model: String) {
        if (id == 0) sideA = sideA.copy(translationModel = model) else sideB = sideB.copy(translationModel = model)
        prefs.edit().putString("side_${id}_translate", model).apply()
    }

    fun swapLanguages() {
        val a = sideA.languageCode
        val asrA = sideA.asrModel
        setLanguage(0, sideB.languageCode)
        setLanguage(1, a)
        setAsrModel(0, sideB.asrModel)
        setAsrModel(1, asrA)
    }

    fun start() {
        if (isListening) return
        val glassesSide = sides.firstOrNull { it.mic == MicLoopbackController.AudioSource.GLASSES }
        val phoneSide = sides.firstOrNull { it.mic != MicLoopbackController.AudioSource.GLASSES }
        if (glassesSide == null || phoneSide == null) {
            status = "Use one Glasses mic and one Phone mic for simultaneous listening"
            return
        }
        val g1 = repository.connectedG1
        if (g1 == null) {
            status = "Connect the glasses first"
            return
        }
        if (!glassesSide.mic.supportsCapture()) return
        messages = emptyList()
        seenKeys.clear()
        partialTranscript = ""
        isListening = true
        status = "Listening on both sides\u2026"

        channels.clear()
        channels.add(buildChannel(glassesSide))
        channels.add(buildChannel(phoneSide))
        if (channels.any {
                val native = it.transcriber as? NativeSpeechTranscriber
                native != null && !native.useExternalAudioPipe
            }) {
            status = "This device cannot feed two microphones into the native recognizer"
            stop()
            return
        }
        for (channel in channels) {
            channel.translationJob = scope.launch(Dispatchers.IO) {
                channel.translation.translatedPhrases.collect { phrases ->
                    val fresh = phrases.filter {
                        val key = "${channel.side.id}-${it.id}"
                        key !in seenKeys && it.translatedText != "Translating..."
                    }
                    if (fresh.isNotEmpty()) {
                        seenKeys.addAll(fresh.map { "${channel.side.id}-${it.id}" })
                        messages = messages + fresh.map {
                            Message(
                                id = it.id,
                                side = channel.side.id,
                                original = it.originalText,
                                translated = it.translatedText,
                                languageCode = channel.side.languageCode
                            )
                        }
                        fresh.forEach {
                            repository.displayManager.enqueue(
                                "${channel.side.name.takeLast(1)}: ${it.translatedText}"
                            )
                        }
                    }
                }
            }
            channel.job = scope.launch(Dispatchers.IO) {
                captureChannel(channel, g1)
            }
        }
    }

    private fun buildChannel(side: Side): Channel {
        val other = sides.firstOrNull { it.id != side.id } ?: side
        val translation = TranslationEngine(
            apiKey = settings.apiKey.value,
            scope = scope,
            context = appContext,
            mlKitManager = settings.mlKitTranslationManager
        ).apply {
            model = side.translationModel
        }
        val transcriber = createTranscriber(side)
        transcriber.sourceLanguage = side.languageCode
        transcriber.onFinalPhrase = { text ->
            translation.queueTranslation(
                text = text,
                sourceLang = side.languageCode,
                targetLang = other.languageCode
            )
        }
        transcriber.start()
        return Channel(side, transcriber, translation)
    }

    private suspend fun captureChannel(channel: Channel, g1: com.example.fahrplan.core.G1) {
        try {
            if (channel.side.mic == MicLoopbackController.AudioSource.GLASSES) {
                g1.setMicrophoneHeadLift(true)
                g1.setMicEnabled(true)
                channel.decoder = Cpp.createLC3Decoder(48_000)
                g1.micData.collect { encoded ->
                    if (!isListening) return@collect
                    val pcm = Cpp.decodeLC3(channel.decoder, encoded, 48_000)
                    if (pcm != null && pcm.isNotEmpty()) channel.transcriber.sendAudio(pcm)
                }
            } else {
                val pipeline = AudioCapturePipeline(appContext)
                val record = pipeline.createAudioRecord(
                    hardwareNSEnabled = true,
                    hardwareAGCEnabled = true,
                    useCommunicationSource = false
                )
                if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
                    status = "${channel.side.name}: phone microphone unavailable"
                    return
                }
                channel.record = record
                record.startRecording()
                val buffer = ByteArray(4096)
                while (isListening && scope.isActive) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read <= 0) continue
                    channel.transcriber.sendAudio(buffer.copyOf(read))
                }
            }
        } catch (e: Exception) {
            status = "${channel.side.name} capture stopped: ${e.localizedMessage}"
        } finally {
            channel.transcriber.commitAudio()
            channel.transcriber.stop()
        }
    }

    fun stop() {
        if (!isListening) return
        isListening = false
        channels.forEach { channel ->
            channel.job?.cancel()
            channel.record?.runCatching { stop() }
            channel.record?.release()
            channel.record = null
            if (channel.decoder != 0L) Cpp.destroyLC3Decoder(channel.decoder)
            channel.decoder = 0L
            channel.translationJob?.cancel()
            channel.transcriber.stop()
        }
        channels.clear()
        repository.connectedG1?.let { g1 ->
            scope.launch { runCatching { g1.setMicEnabled(false) } }
        }
        partialTranscript = ""
        status = "Stopped"
    }

    fun clearMessages() {
        messages = emptyList()
    }

    fun dispose() {
        stop()
    }

    private fun createTranscriber(side: Side): TranscriberEngine = when {
        side.asrModel.startsWith("Native", ignoreCase = true) ->
            NativeSpeechTranscriber(scope, appContext)
        side.asrModel == SettingsViewModel.MODEL_OFFLINE_THAI_ZIPFORMER ||
            (side.asrModel == SettingsViewModel.MODEL_LOCAL_OFFLINE && side.languageCode == "th") ->
            SherpaZipformerThaiTranscriber(scope, appContext, ZipformerModelSpec.THAI)
        side.asrModel == SettingsViewModel.MODEL_OFFLINE_ENGLISH_ZIPFORMER ||
            (side.asrModel == SettingsViewModel.MODEL_LOCAL_OFFLINE && side.languageCode == "en") ->
            SherpaZipformerThaiTranscriber(scope, appContext, ZipformerModelSpec.ENGLISH)
        else -> CloudWhisperTranscriber(scope, settings.apiKey.value)
    }

    private fun MicLoopbackController.AudioSource.supportsCapture(): Boolean = true
}

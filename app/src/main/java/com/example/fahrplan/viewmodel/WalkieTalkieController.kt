package com.example.fahrplan.viewmodel

import android.content.Context
import android.media.AudioRecord
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.fahrplan.controller.MicLoopbackController
import com.example.fahrplan.cpp.Cpp
import com.example.fahrplan.download.ZipformerModelSpec
import com.example.fahrplan.repository.G1Repository
import com.example.fahrplan.transcribe.CloudWhisperTranscriber
import com.example.fahrplan.transcribe.NativeSpeechTranscriber
import com.example.fahrplan.transcribe.SherpaZipformerThaiTranscriber
import com.example.fahrplan.transcribe.TranscriberEngine
import com.example.fahrplan.translator.TranslationEngine
import com.example.fahrplan.utils.AudioCapturePipeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Merged-microphone conversation translator.
 *
 * One shared microphone feeds both language pipelines at the same time. Each side still has its own
 * speech and translation model; the two strict-language models ignore the other language, so an
 * English phrase lands on the English side and a Thai phrase on the Thai side. This avoids opening
 * two capture sessions (which crashes or silences one mic on most devices).
 */
class WalkieTalkieController(
    private val appContext: Context,
    private val settings: SettingsViewModel,
    private val repository: G1Repository,
    private val scope: CoroutineScope
) {
    companion object {
        private const val TAG = "WalkieTalkie"
    }

    data class Side(
        val id: Int,
        val name: String,
        val languageCode: String,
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
        var translationJob: Job? = null,
        var stateJob: Job? = null
    )

    private val prefs = appContext.getSharedPreferences("walkie_settings", Context.MODE_PRIVATE)

    var sideA by mutableStateOf(loadSide(0, "en"))
        private set
    var sideB by mutableStateOf(loadSide(1, "th"))
        private set

    val sides: List<Side> get() = listOf(sideA, sideB)

    var sharedMic by mutableStateOf(loadMic())
        private set

    var messages by mutableStateOf<List<Message>>(emptyList())
        private set

    var isListening by mutableStateOf(false)
        private set

    var status by mutableStateOf("Start when both people are ready")
        private set

    var partialA by mutableStateOf("")
        private set
    var partialB by mutableStateOf("")
        private set
    var errorA by mutableStateOf<String?>(null)
        private set
    var errorB by mutableStateOf<String?>(null)
        private set

    private val channels = mutableListOf<Channel>()
    private val seenKeys = mutableSetOf<String>()
    private val displayMutex = Mutex()
    private var captureJob: Job? = null
    private var record: AudioRecord? = null
    private var decoder: Long = 0L

    private fun loadMic(): MicLoopbackController.AudioSource {
        val name = prefs.getString("mergemic", MicLoopbackController.AudioSource.PHONE.name)
            ?: MicLoopbackController.AudioSource.PHONE.name
        return MicLoopbackController.AudioSource.entries.firstOrNull { it.name == name }
            ?: MicLoopbackController.AudioSource.PHONE
    }

    private fun loadSide(id: Int, defaultLang: String): Side {
        val name = if (id == 0) "Person A" else "Person B"
        val lang = prefs.getString("m_side_${id}_lang", defaultLang) ?: defaultLang
        val asr = prefs.getString("m_side_${id}_asr", defaultAsr(defaultLang)) ?: defaultAsr(defaultLang)
        val tr = prefs.getString("v3_side_${id}_translate", TranslationEngine.MODEL_GOOGLE_OFFLINE)
            ?: TranslationEngine.MODEL_GOOGLE_OFFLINE
        return Side(id, name, lang, asr, tr)
    }

    private fun defaultAsr(language: String): String =
        if (language == "th") SettingsViewModel.MODEL_OFFLINE_THAI_ZIPFORMER else "Native (Android)"

    fun setLanguage(id: Int, code: String) {
        if (id == 0) sideA = sideA.copy(languageCode = code) else sideB = sideB.copy(languageCode = code)
        prefs.edit().putString("m_side_${id}_lang", code).apply()
    }

    fun setAsrModel(id: Int, model: String) {
        if (id == 0) sideA = sideA.copy(asrModel = model) else sideB = sideB.copy(asrModel = model)
        prefs.edit().putString("m_side_${id}_asr", model).apply()
    }

    fun setTranslationModel(id: Int, model: String) {
        if (id == 0) sideA = sideA.copy(translationModel = model) else sideB = sideB.copy(translationModel = model)
        prefs.edit().putString("v3_side_${id}_translate", model).apply()
    }

    fun setMic(source: MicLoopbackController.AudioSource) {
        sharedMic = source
        prefs.edit().putString("mergemic", source.name).apply()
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
        if (sharedMic == MicLoopbackController.AudioSource.GLASSES && repository.connectedG1 == null) {
            status = "Connect the glasses first, or use the Phone mic"
            return
        }
        messages = emptyList()
        seenKeys.clear()
        partialA = ""
        partialB = ""
        errorA = null
        errorB = null
        isListening = true
        status = "Listening on the shared microphone\u2026"

        channels.clear()
        channels.add(buildChannel(sideA))
        channels.add(buildChannel(sideB))
        channels.forEach { channel ->
            channel.translationJob = scope.launch(Dispatchers.IO) {
                channel.translation.translatedPhrases.collect { phrases ->
                    val fresh = phrases.filter {
                        val key = "${channel.side.id}-${it.id}"
                        key !in seenKeys && it.translatedText != "Translating..."
                    }
                    if (fresh.isNotEmpty()) {
                        seenKeys.addAll(fresh.map { "${channel.side.id}-${it.id}" })
                        scope.launch(Dispatchers.Main) {
                            messages = messages + fresh.map {
                                Message(
                                    id = it.id,
                                    side = channel.side.id,
                                    original = it.originalText,
                                    translated = it.translatedText,
                                    languageCode = channel.side.languageCode
                                )
                            }
                        }
                        fresh.forEach {
                            scope.launch {
                                displayMutex.withLock {
                                    runCatching {
                                        repository.displayManager.enqueue(
                                            "${channel.side.name.takeLast(1)}: ${it.translatedText}"
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            channel.stateJob = scope.launch {
                launch {
                    channel.transcriber.partialTranscript.collect { text ->
                        if (channel.side.id == 0) partialA = text else partialB = text
                    }
                }
                launch {
                    channel.transcriber.error.collect { error ->
                        if (channel.side.id == 0) errorA = error else errorB = error
                        if (!error.isNullOrBlank()) status = "${channel.side.name}: $error"
                    }
                }
                launch {
                    channel.translation.apiError.collect { error ->
                        if (!error.isNullOrBlank()) {
                            if (channel.side.id == 0) errorA = error else errorB = error
                            status = "${channel.side.name} translation: $error"
                        }
                    }
                }
            }
        }
        captureJob = scope.launch(Dispatchers.IO) { captureShared() }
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
            Log.i(TAG, "${side.name} final: $text")
            translation.queueTranslation(
                text = text,
                sourceLang = side.languageCode,
                targetLang = other.languageCode
            )
        }
        transcriber.start()
        return Channel(side, transcriber, translation)
    }

    private suspend fun captureShared() {
        try {
            if (sharedMic == MicLoopbackController.AudioSource.GLASSES) {
                val g1 = repository.connectedG1 ?: return
                g1.setMicrophoneHeadLift(true)
                g1.setMicEnabled(true)
                decoder = Cpp.createLC3Decoder(48_000)
                var packets = 0
                var lastLog = 0L
                g1.micData.collect { encoded ->
                    if (!isListening) return@collect
                    val pcm = Cpp.decodeLC3(decoder, encoded, 48_000)
                    if (pcm != null && pcm.isNotEmpty()) {
                        channels.forEach { it.transcriber.sendAudio(pcm) }
                    }
                    packets++
                    val now = System.currentTimeMillis()
                    if (now - lastLog >= 2_000L) {
                        Log.i(TAG, "glasses packets=$packets pcm=${pcm?.size ?: 0}")
                        lastLog = now
                    }
                }
            } else {
                val pipeline = AudioCapturePipeline(appContext)
                val rec = pipeline.createAudioRecord(
                    hardwareNSEnabled = true,
                    hardwareAGCEnabled = true,
                    useCommunicationSource = false
                )
                if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
                    status = "Phone microphone unavailable"
                    return
                }
                record = rec
                rec.startRecording()
                val buffer = ByteArray(4096)
                var total = 0L
                var lastLog = 0L
                while (isListening && scope.isActive) {
                    val read = rec.read(buffer, 0, buffer.size)
                    if (read <= 0) continue
                    val pcm = buffer.copyOf(read)
                    channels.forEach { it.transcriber.sendAudio(pcm) }
                    total += read
                    val now = System.currentTimeMillis()
                    if (now - lastLog >= 2_000L) {
                        Log.i(TAG, "phone bytes=$total")
                        lastLog = now
                    }
                }
            }
        } catch (e: Exception) {
            status = "Microphone stopped: ${e.localizedMessage}"
        } finally {
            channels.forEach {
                it.transcriber.commitAudio()
                it.transcriber.stop()
            }
        }
    }

    fun stop() {
        if (!isListening) return
        isListening = false
        captureJob?.cancel()
        captureJob = null
        record?.runCatching { stop() }
        record?.release()
        record = null
        if (decoder != 0L) Cpp.destroyLC3Decoder(decoder)
        decoder = 0L
        channels.forEach {
            it.translationJob?.cancel()
            it.stateJob?.cancel()
            it.transcriber.stop()
        }
        channels.clear()
        repository.connectedG1?.let { g1 ->
            scope.launch { runCatching { g1.setMicEnabled(false) } }
        }
        partialA = ""
        partialB = ""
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
}

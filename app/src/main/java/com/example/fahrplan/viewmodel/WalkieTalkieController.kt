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
import kotlinx.coroutines.delay
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.IdentifiedLanguage
import kotlinx.coroutines.Job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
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

    private data class FinalCandidate(
        val sideId: Int,
        val text: String,
        val confidence: Double,
        val atMs: Long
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
    private val arbiterMutex = Mutex()
    private val pendingFinals = mutableListOf<FinalCandidate>()
    private var arbitrationJob: Job? = null
    private val arbiterClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .build()
    }
    private val pcmLock = Any()
    private val pcmHistory = ArrayDeque<ByteArray>()
    private var pcmHistoryBytes = 0
    private val maxPcmHistoryBytes = 48_000 * 2 * 8 // last 8 s of 48 kHz PCM16

    private fun loadMic(): MicLoopbackController.AudioSource {
        val name = prefs.getString("mergemic", MicLoopbackController.AudioSource.PHONE.name)
            ?: MicLoopbackController.AudioSource.PHONE.name
        return MicLoopbackController.AudioSource.entries.firstOrNull { it.name == name }
            ?: MicLoopbackController.AudioSource.PHONE
    }

    private fun loadSide(id: Int, defaultLang: String): Side {
        val name = if (id == 0) "Person A" else "Person B"
        val lang = prefs.getString("v4_side_${id}_lang", defaultLang) ?: defaultLang
        val asr = prefs.getString("v4_side_${id}_asr", defaultAsr(defaultLang)) ?: defaultAsr(defaultLang)
        val tr = prefs.getString("v4_side_${id}_translate", TranslationEngine.MODEL_GOOGLE_OFFLINE)
            ?: TranslationEngine.MODEL_GOOGLE_OFFLINE
        return Side(id, name, lang, asr, tr)
    }

    private fun defaultAsr(language: String): String =
        if (language == "th") SettingsViewModel.MODEL_OFFLINE_THAI_ZIPFORMER
        else SettingsViewModel.MODEL_OFFLINE_ENGLISH_ZIPFORMER


    fun setLanguage(id: Int, code: String) {
        if (id == 0) sideA = sideA.copy(languageCode = code) else sideB = sideB.copy(languageCode = code)
        prefs.edit().putString("v4_side_${id}_lang", code).apply()
    }

    fun setAsrModel(id: Int, model: String) {
        if (id == 0) sideA = sideA.copy(asrModel = model) else sideB = sideB.copy(asrModel = model)
        prefs.edit().putString("v4_side_${id}_asr", model).apply()
        // A 1:1 ONNX bundle only decodes its own language; lock the side rather than allowing an
        // incompatible pair like "Offline Thai" + English.
        SettingsViewModel.lockedSourceLanguageForModel(model)?.let { setLanguage(id, it) }
    }

    fun setTranslationModel(id: Int, model: String) {
        if (id == 0) sideA = sideA.copy(translationModel = model) else sideB = sideB.copy(translationModel = model)
                prefs.edit().putString("v4_side_${id}_translate", model).apply()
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
        clearPcmHistory()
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
                        // Glasses carry only Person B -> Person A's language. Person A's
                        // translation stays in the phone chat, so the lens never flips direction.
                        if (channel.side.id == 1) {
                            fresh.forEach { phrase ->
                                val otherLang = sides.firstOrNull { it.id != channel.side.id }
                                    ?.languageCode ?: channel.side.languageCode
                                scope.launch {
                                    displayMutex.withLock {
                                        runCatching {
                                            repository.displayManager.showWalkieTranslation(
                                                srcLang = channel.side.languageCode,
                                                dstLang = otherLang,
                                                text = phrase.translatedText
                                            )
                                        }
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
        val translation = TranslationEngine(
            apiKey = settings.apiKey.value,
            scope = scope,
            context = appContext,
            mlKitManager = settings.mlKitTranslationManager
        ).apply {
            model = side.translationModel
            maxContextSize = 16
        }
        val transcriber = createTranscriber(side)
        transcriber.sourceLanguage = side.languageCode
        transcriber.onFinalPhrase = { text ->
            Log.i(TAG, "${side.name} final: $text")
            submitFinal(side, text)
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
                        appendPcm(pcm)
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
                    appendPcm(pcm)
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
        arbitrationJob?.cancel()
        arbitrationJob = null
        pendingFinals.clear()
        clearPcmHistory()
        captureJob?.cancel()
        captureJob = null
        record?.runCatching { stop() }
        record?.release()
        record = null
        if (decoder != 0L) Cpp.destroyLC3Decoder(decoder)
        decoder = 0L
        channels.forEach { channel ->
            channel.translationJob?.cancel()
            channel.stateJob?.cancel()
            channel.transcriber.stop()
        }
        channels.clear()
        runCatching { repository.displayManager.setWalkieMode(false) }
        runCatching { repository.displayManager.stopNativeMode() }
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

    private fun submitFinal(side: Side, text: String) {
        if (text.isBlank()) return
        scope.launch {
            val confidence = languageConfidence(text, side.languageCode)
            if (confidence < 0.45) {
                Log.i(TAG, "Dropped low-confidence ${side.languageCode} text: $text ($confidence)")
                return@launch
            }
            arbiterMutex.withLock {
                val now = System.currentTimeMillis()
                pendingFinals.removeAll { now - it.atMs > 1_500L }
                pendingFinals.add(FinalCandidate(side.id, text, confidence, now))
                arbitrationJob?.cancel()
                arbitrationJob = scope.launch {
                    delay(700L)
                    arbiterMutex.withLock {
                        if (pendingFinals.isEmpty()) return@withLock
                        val candidates = pendingFinals.toList()
                        pendingFinals.clear()
                        val winner = if (candidates.size >= 2) {
                            val language = detectAudioLanguage()
                            Log.i(TAG, "Audio language detected: $language")
                            candidates.firstOrNull {
                                sides.firstOrNull { side -> side.id == it.sideId }
                                    ?.languageCode?.take(2)?.equals(language, true) == true
                            } ?: fallbackWinner(candidates)
                        } else {
                            candidates.firstOrNull()
                        }
                        if (winner != null) commitWinner(winner)
                    }
                }
            }
        }
    }

    private fun fallbackWinner(candidates: List<FinalCandidate>): FinalCandidate? =
        candidates.firstOrNull {
            sides.firstOrNull { side -> side.id == it.sideId }
                ?.languageCode?.startsWith("en") == true
        } ?: candidates.maxByOrNull { it.confidence }

    /**
     * Acoustic language check: send the last few seconds of the shared mic to Whisper and use the
     * detected language to pick the candidate. This is the only reliable way to reject a model that
     * transliterates the other language.
     */
    private suspend fun detectAudioLanguage(): String? {
        val apiKey = settings.apiKey.value
        if (apiKey.isBlank()) return null
        val pcm = snapshotPcm()
        if (pcm.size < 48_000) return null
        val wav = wavBytes(pcm)
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", "utterance.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .addFormDataPart("model", "whisper-1")
            .addFormDataPart("response_format", "verbose_json")
            .build()
        return try {
            val request = Request.Builder()
                .url("https://api.openai.com/v1/audio/transcriptions")
                .addHeader("Authorization", "Bearer $apiKey")
                .post(body)
                .build()
            val raw = withContext(Dispatchers.IO) {
                arbiterClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        Log.w(TAG, "Whisper language HTTP ${response.code}")
                        return@withContext null
                    }
                    response.body?.string()
                }
            } ?: return null
            val language = JSONObject(raw).optString("language").lowercase()
            when {
                language.contains("thai") -> "th"
                language.contains("english") -> "en"
                language.length >= 2 -> language.take(2)
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Whisper language failed: ${e.message}")
            null
        }
    }

    private fun appendPcm(pcm: ByteArray) {
        synchronized(pcmLock) {
            pcmHistory.addLast(pcm.copyOf())
            pcmHistoryBytes += pcm.size
            while (pcmHistoryBytes > maxPcmHistoryBytes && pcmHistory.isNotEmpty()) {
                pcmHistoryBytes -= pcmHistory.removeFirst().size
            }
        }
    }

    private fun snapshotPcm(): ByteArray = synchronized(pcmLock) {
        val out = ByteArray(pcmHistoryBytes)
        var offset = 0
        for (chunk in pcmHistory) {
            chunk.copyInto(out, offset)
            offset += chunk.size
        }
        out
    }

    private fun clearPcmHistory() = synchronized(pcmLock) {
        pcmHistory.clear()
        pcmHistoryBytes = 0
    }

    private fun wavBytes(pcm: ByteArray): ByteArray {
        val header = ByteArray(44)
        fun putInt(offset: Int, value: Int) {
            header[offset] = (value and 0xFF).toByte()
            header[offset + 1] = ((value ushr 8) and 0xFF).toByte()
            header[offset + 2] = ((value ushr 16) and 0xFF).toByte()
            header[offset + 3] = ((value ushr 24) and 0xFF).toByte()
        }
        "RIFF".toByteArray().copyInto(header, 0)
        putInt(4, 36 + pcm.size)
        "WAVE".toByteArray().copyInto(header, 8)
        "fmt ".toByteArray().copyInto(header, 12)
        putInt(16, 16)
        header[20] = 1 // PCM
        header[22] = 1 // mono
        putInt(24, 48_000)
        putInt(28, 96_000)
        header[32] = 2
        header[34] = 16
        "data".toByteArray().copyInto(header, 36)
        putInt(40, pcm.size)
        return header + pcm
    }

    private fun commitWinner(winner: FinalCandidate) {
        val side = sides.firstOrNull { it.id == winner.sideId } ?: return
        val other = sides.firstOrNull { it.id != winner.sideId } ?: return
        val channel = channels.firstOrNull { it.side.id == winner.sideId }
        val otherChannel = channels.firstOrNull { it.side.id == other.id }
        channel?.translation?.queueTranslation(
            text = winner.text,
            sourceLang = side.languageCode,
            targetLang = other.languageCode
        )
        // Cut the losing side's in-progress utterance so overlapping speakers do not both
        // produce a translation from the same mixed audio.
        otherChannel?.transcriber?.clearLive()
        channel?.transcriber?.clearLive()
        status = "${side.name} speaking\u2026"
        Log.i(
            TAG,
            "Arbiter picked ${side.name} (${side.languageCode}) conf=${winner.confidence}: ${winner.text}"
        )
    }

    private suspend fun languageConfidence(text: String, expected: String): Double =
        suspendCancellableCoroutine { cont ->
            LanguageIdentification.getClient()
                .identifyPossibleLanguages(text)
                .addOnSuccessListener { languages: List<IdentifiedLanguage> ->
                    val target = expected.take(2).lowercase()
                    val match = languages.firstOrNull {
                        it.languageTag.take(2).lowercase() == target
                    }
                    if (cont.isActive) cont.resume(match?.confidence?.toDouble() ?: 0.0)
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(0.0)
                }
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

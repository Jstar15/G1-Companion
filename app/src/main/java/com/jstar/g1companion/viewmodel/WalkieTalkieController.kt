package com.jstar.g1companion.viewmodel

import android.content.Context
import android.media.AudioRecord
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jstar.g1companion.service.MicLoopbackController
import com.jstar.g1companion.cpp.Cpp
import com.jstar.g1companion.download.ZipformerModelSpec
import com.jstar.g1companion.repository.G1Repository
import com.jstar.g1companion.transcribe.CloudWhisperTranscriber
import com.jstar.g1companion.transcribe.NativeSpeechTranscriber
import com.jstar.g1companion.transcribe.SherpaZipformerThaiTranscriber
import com.jstar.g1companion.transcribe.SpokenLanguageClassifier
import com.jstar.g1companion.utils.TranscriptProcessor
import com.jstar.g1companion.utils.textstabilizer.TranscriptStabilizer
import com.jstar.g1companion.transcribe.TranscriberEngine
import com.jstar.g1companion.translator.TranslationEngine
import com.jstar.g1companion.utils.AudioCapturePipeline
import com.jstar.g1companion.utils.G1HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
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
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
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

        /** Minimum restricted-pair probability before the acoustic verdict overrides the text arbiter. */
        private const val LID_CONFIDENCE = 0.6f

        /** Offline text is already final, so flush an unfinished tail quickly (Translate uses 900 ms). */
        private const val WALKIE_TAIL_FLUSH_MS = 350L

        /** Longest we hold the first final waiting for the other recognizer before deciding. */
        private const val ARBITRATION_WAIT_MS = 500L

        /** Per-language logit offsets for the restricted language ID (tuned on the benchmark clips). */
        // Whisper-tiny (int8) scores Thai ~3 logits below English even on Thai audio; +3.5 gave 94%
        // balanced accuracy on 173 Thai/English clips (plain argmax: 77%). Re-tune if the model
        // changes. Other languages default to 0.
        private val LANGUAGE_BIAS: Map<String, Float> = mapOf("th" to 3.5f)
    }

    /**
     * Which language(s) the shared mic listens for. [AUTO] runs both recognizers and lets the
     * acoustic language classifier pick the winner; a pinned side feeds only that side's recognizer.
     */
    enum class ListenMode(val sideId: Int) { AUTO(-1), SIDE_A(0), SIDE_B(1) }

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
        val languageCode: String,
        val alternateOriginal: String? = null,
        val isFlipping: Boolean = false
    )

    private class Channel(
        val side: Side,
        val transcriber: TranscriberEngine,
        val translation: TranslationEngine,
        var translationJob: Job? = null,
        var stateJob: Job? = null,
        /** Splits a long recognised segment into short chunks, exactly like the Translate page. */
        val stabilizer: TranscriptStabilizer? = null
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

    var listenMode by mutableStateOf(
        ListenMode.entries.firstOrNull { it.name == prefs.getString("v4_listen_mode", null) }
            ?: ListenMode.AUTO
    )
        private set

    /**
     * Beta: use the trained Thai/English head instead of Whisper logits + bias. On 173 real clips the
     * head scored 87% vs 94% for the tuned logits, so it is off by default.
     */
    var useTrainedHead by mutableStateOf(prefs.getBoolean("v4_lid_trained_head", false))
        private set

    fun toggleTrainedHead() {
        useTrainedHead = !useTrainedHead
        prefs.edit().putBoolean("v4_lid_trained_head", useTrainedHead).apply()
    }

    /**
     * True from the moment listening is requested until every speech model has finished loading.
     * The offline ONNX engines take several seconds (the English Parakeet far longer) to load, and
     * nothing is transcribed until then, so the UI must not claim it is listening yet.
     */
    var isPreparing by mutableStateOf(false)
        private set

    private var readinessJob: Job? = null

    /** True while the acoustic classifier is working out which language was just spoken. */
    var detectingLanguage by mutableStateOf(false)
        private set

    private val languageClassifier = SpokenLanguageClassifier(appContext)

    /** Whether the downloadable language detector is installed (Auto falls back to text scoring without it). */
    var detectorReady by mutableStateOf(languageClassifier.isAvailable())
        private set

    var messages by mutableStateOf<List<Message>>(emptyList())
        private set

    var isListening by mutableStateOf(false)
        private set

    var status by mutableStateOf("Start when both people are ready")
        private set

    /**
     * Blocking problem that prevented a session from starting (e.g. a missing offline model).
     * Rendered in red above the Start button; cleared on a successful start.
     */
    var blockingError by mutableStateOf<String?>(null)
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
    private val channelsLock = Any()
    private val seenKeys = mutableSetOf<String>()
    private val seenKeysLock = Any()
    private val displayMutex = Mutex()
    private var captureJob: Job? = null
    /**
     * The session builder launched by [start].
     *
     * It waits for [teardownJob] first, so a fast stop()â†’start() cannot have the new channels,
     * AudioRecord and LC3 decoder wiped by the previous session's teardown.
     */
    private var sessionStartJob: Job? = null
    /** The in-flight [stop] teardown, joined by the next [start]. */
    private var teardownJob: Job? = null
    private var capturePipeline: AudioCapturePipeline? = null
    private var record: AudioRecord? = null
    private var decoder: Long = 0L
    private val arbiterMutex = Mutex()
    private val pendingFinals = mutableListOf<FinalCandidate>()
    private val pendingFinalsLock = Any()
    private var arbitrationJob: Job? = null
    /** True from the first final of an utterance until its winner is being decided (guarded by [arbiterMutex]). */
    @Volatile private var arbitrationRunning = false
    @Volatile private var lastWinnerSideId: Int = -1
    @Volatile private var lastWinnerAtMs: Long = 0L
    @Volatile private var whisperArbiterDisabled: Boolean = false
    private val pendingAlternatesLock = Any()
    private val pendingAlternates = mutableMapOf<String, String>()
    private val arbiterClient by lazy {
        G1HttpClient.client(connectSec = 6, readSec = 18)
    }
    private val languageIdentifier = LanguageIdentification.getClient()
    // Teardown must outlive the caller's scope: stop() is also called from dispose() while the
    // owning scope is being cancelled.
    private val teardownScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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

    private fun hasSeenKey(key: String): Boolean = synchronized(seenKeysLock) { key in seenKeys }

    private fun markSeenKeys(keys: Collection<String>) {
        synchronized(seenKeysLock) { seenKeys.addAll(keys) }
    }

    /** Snapshot so the capture loop never iterates a list that teardown is clearing. */
    private fun snapshotChannels(): List<Channel> = synchronized(channelsLock) { channels.toList() }

    private fun loadSide(id: Int, defaultLang: String): Side {
        val name = if (id == 0) "Person A" else "Person B"
        val lang = prefs.getString("v4_side_${id}_lang", defaultLang) ?: defaultLang
        val asr = prefs.getString("v4_side_${id}_asr", defaultAsr(defaultLang)) ?: defaultAsr(defaultLang)
        val tr = prefs.getString(
            "v4_side_${id}_translate",
            com.jstar.g1companion.download.ModelReadinessMessage.LOCAL_TRANSLATION_ENGINE
        ) ?: com.jstar.g1companion.download.ModelReadinessMessage.LOCAL_TRANSLATION_ENGINE
        return Side(id, name, lang, asr, tr)
    }

    private fun defaultAsr(language: String): String =
        // Any language we ship a 1:1 bundle for gets it (th/en/es); everything else keeps the
        // historical English default, which is also the cloud path's fallback.
        com.jstar.g1companion.download.ZipformerModelSpec.ALL
            .firstOrNull { it.languageCode == language }?.modelName
            ?: SettingsViewModel.MODEL_OFFLINE_ENGLISH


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
        val changed = sharedMic != source
        sharedMic = source
        prefs.edit().putString("mergemic", source.name).apply()
        if (changed && isListening) {
            stop()
            start()
        }
    }

    /** Re-checks whether the language detector model has been installed since the screen opened. */
    fun refreshDetector() {
        detectorReady = languageClassifier.isAvailable()
    }

    fun selectListenMode(mode: ListenMode) {
        if (mode == listenMode) return
        listenMode = mode
        prefs.edit().putString("v4_listen_mode", mode.name).apply()
        detectorReady = languageClassifier.isAvailable()
        synchronized(pendingFinalsLock) { pendingFinals.clear() }
        arbitrationJob?.cancel()
        arbitrationRunning = false
        detectingLanguage = false
    }

    /** Channels that should receive microphone audio under the current [listenMode]. */
    private fun audioTargets(): List<Channel> {
        val mode = listenMode
        return snapshotChannels().filter { mode == ListenMode.AUTO || it.side.id == mode.sideId }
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
            blockingError = "Connect the glasses first, or use the Phone mic"
            return
        }
        // Both sides' offline engines have to exist before the microphone opens; otherwise the
        // screen says "Listening" while nothing can ever be transcribed or translated.
        val modelProblem = com.jstar.g1companion.download.ModelReadinessMessage
            .asrMessage(appContext, sideA.asrModel)
            ?: com.jstar.g1companion.download.ModelReadinessMessage
                .asrMessage(appContext, sideB.asrModel)
            ?: com.jstar.g1companion.download.ModelReadinessMessage
                .translationMessage(appContext, sideA.translationModel)
            ?: com.jstar.g1companion.download.ModelReadinessMessage
                .translationMessage(appContext, sideB.translationModel)
        if (modelProblem != null) {
            status = "Not started"
            blockingError = modelProblem
            return
        }
        blockingError = null
        detectorReady = languageClassifier.isAvailable()
        messages = emptyList()
        synchronized(seenKeysLock) { seenKeys.clear() }
        synchronized(pendingFinalsLock) { pendingFinals.clear() }
        synchronized(pendingAlternatesLock) { pendingAlternates.clear() }
        lastWinnerSideId = -1
        lastWinnerAtMs = 0L
        clearPcmHistory()
        partialA = ""
        partialB = ""
        errorA = null
        errorB = null
        isListening = true
        isPreparing = true
        status = "Loading speech models\u2026 not listening yet"

        // stop() hands its cleanup to teardownScope; that cleanup clears `channels` and releases the
        // per-side engines. Building the new session before it finishes let a rapid stop()â†’start()
        // lose its channels, record and decoder to the old teardown.
        val pendingTeardown = teardownJob
        teardownJob = null
        sessionStartJob?.cancel()
        sessionStartJob = scope.launch(Dispatchers.Default) {
            runCatching { pendingTeardown?.join() }
            if (!isListening) return@launch
            buildSession()
        }
    }

    /** Builds the per-side channels and starts the shared capture loop. */
    private fun buildSession() {
        synchronized(channelsLock) {
            if (!isListening || channels.isNotEmpty()) return
            channels.clear()
            channels.add(buildChannel(sideA))
            channels.add(buildChannel(sideB))
        }
        // Iterate a snapshot: finishTeardown() clears `channels` under the same lock.
        snapshotChannels().forEach { channel ->
            channel.translationJob = scope.launch(Dispatchers.IO) {
                channel.translation.translatedPhrases.collect { phrases ->
                    val fresh = phrases.filter {
                        val key = "${channel.side.id}-${it.id}"
                        // Wait for isFinal so streaming Local ONNX (NLLB) hypotheses don't mark
                        // the phrase as seen on the very first decoded word and drop the rest.
                        it.isFinal && it.translatedText != "Translating..." && !hasSeenKey(key)
                    }
                    if (fresh.isNotEmpty()) {
                        markSeenKeys(fresh.map { "${channel.side.id}-${it.id}" })
                        scope.launch(Dispatchers.Main) {
                            messages = messages + fresh.map {
                                val altKey = "${channel.side.id}|${it.originalText.trim()}"
                                val altText = synchronized(pendingAlternatesLock) {
                                    pendingAlternates.remove(altKey)
                                }
                                Message(
                                    id = it.id,
                                    side = channel.side.id,
                                    original = it.originalText,
                                    translated = it.translatedText,
                                    languageCode = channel.side.languageCode,
                                    alternateOriginal = altText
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
                        // Same as Translate: stream the running text through the chunker so each
                        // sentence/clause is translated as soon as it is complete.
                        channel.stabilizer?.processTranscript(text, channel.side.languageCode, scope)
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
        // Track model loading so the UI can say "loading" until every engine is really ready.
        readinessJob?.cancel()
        // Speech engines only: the NLLB translator loads lazily on the first phrase, while the
        // mic is already live, so it must not flip the UI back to "not listening yet".
        val loadingFlows = snapshotChannels().map { it.transcriber.isLocalInitializing }
        readinessJob = scope.launch {
            kotlinx.coroutines.flow.combine(loadingFlows) { states -> states.any { it } }
                .collect { loading ->
                    if (!isListening) return@collect
                    isPreparing = loading
                    status = if (loading) "Loading speech models\u2026 not listening yet"
                    else "Ready \u2014 listening now"
                }
        }
        // The join above can take a moment; stop() may have run in the meantime, in which case
        // launching the capture loop would resurrect a session the user already stopped.
        if (!isListening) return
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
            deepSeekApiKey = settings.deepSeekApiKey.value
            maxContextSize = 16
        }
        val transcriber = createTranscriber(side)
        transcriber.sourceLanguage = side.languageCode
        // Exactly what the Translate page does for every engine: stream the running text through the
        // language's chunking strategy, translate each clause/sentence as soon as it is complete, and
        // keep only the unfinished remainder live. (Native Android recognition in particular only
        // finalises after a long pause, so without this a whole minute of speech arrived as one block.)
        val stabilizer = TranscriptProcessor.createStabilizer(
            sourceLangSupplier = { side.languageCode },
            onValidChunk = { chunk, remainder ->
                transcriber.updateLiveText(remainder)
                Log.i(TAG, "${side.name} chunk: $chunk")
                submitFinal(side, chunk)
            },
            onDropChunk = { remainder -> transcriber.updateLiveText(remainder) }
        ).also {
            // Streaming engines (Native, cloud) emit growing partials, so a short pause mid-sentence
            // must not flush: use the same debounce as Translate. Offline engines hand over whole,
            // already-final segments, so their unfinished tail can flush quickly.
            it.debounceDelayMs = if (transcriber is SherpaZipformerThaiTranscriber) {
                minOf(settings.debounceDelayMs.value, WALKIE_TAIL_FLUSH_MS)
            } else {
                settings.debounceDelayMs.value
            }
        }
        if (transcriber !is SherpaZipformerThaiTranscriber) {
            // Engines that emit a final phrase (Native, cloud): what is left after the chunker has
            // already sent its chunks is the final remainder, as on the Translate page.
            transcriber.onFinalPhrase = { text ->
                stabilizer.clear()
                val clean = text.trim()
                if (clean.isNotEmpty() &&
                    TranscriptProcessor.isExpectedLanguage(clean, side.languageCode) &&
                    !TranscriptProcessor.isGibberish(clean)
                ) {
                    Log.i(TAG, "${side.name} final: $clean")
                    submitFinal(side, clean)
                }
            }
        }
        transcriber.start()
        return Channel(side, transcriber, translation, stabilizer = stabilizer)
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
                        audioTargets().forEach { it.transcriber.sendAudio(pcm) }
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
                capturePipeline = pipeline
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
                    if (read < 0) {
                        // A negative read means the record was invalidated (DEAD_OBJECT, for
                        // example). Continuing used to spin this loop at 100% CPU forever.
                        Log.e(TAG, "AudioRecord.read returned $read; stopping capture")
                        status = "Microphone stopped (read error $read)"
                        break
                    }
                    if (read == 0) continue
                    val pcm = buffer.copyOf(read)
                    appendPcm(pcm)
                    audioTargets().forEach { it.transcriber.sendAudio(pcm) }
                    total += read
                    val now = System.currentTimeMillis()
                    if (now - lastLog >= 2_000L) {
                        Log.i(TAG, "phone bytes=$total")
                        lastLog = now
                    }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            status = "Microphone stopped: ${e.localizedMessage}"
        } finally {
            // Release everything this loop owns BEFORE it reports completion. stop() joins this
            // job, so releasing here guarantees the native decoder and the AudioRecord are gone
            // before anything else can touch them.
            runCatching { record?.stop() }
            runCatching { record?.release() }
            record = null
            runCatching { capturePipeline?.releaseAudioEffects() }
            capturePipeline = null
            if (decoder != 0L) {
                runCatching { Cpp.destroyLC3Decoder(decoder) }
                decoder = 0L
            }
            snapshotChannels().forEach {
                runCatching { it.transcriber.commitAudio() }
                runCatching { it.transcriber.stop() }
            }
        }
    }

    fun stop() {
        if (!isListening) return
        isListening = false
        isPreparing = false
        readinessJob?.cancel()
        readinessJob = null
        status = "Stopped"
        partialA = ""
        partialB = ""
        // A start that is still waiting on the previous teardown must not build a session the user
        // has already stopped. Capture it before clearing the field: the teardown below has to await
        // *this* job, and reading the field later would either see null (never awaited) or a newer
        // start() that must not be cancelled.
        val startJob = sessionStartJob
        sessionStartJob = null
        startJob?.cancel()
        arbitrationJob?.cancel()
        arbitrationRunning = false
        arbitrationJob = null
        synchronized(pendingFinalsLock) { pendingFinals.clear() }
        clearPcmHistory()
        val job = captureJob
        captureJob = null
        // Chain the cleanups: a second stop() (or a stop during a previous teardown) must not run
        // finishTeardown() concurrently with the first, and the capture loop has to be gone before
        // `channels` is cleared. Joining the previous teardown first makes both guarantees hold.
        val previousTeardown = teardownJob
        teardownJob = teardownScope.launch {
            runCatching { previousTeardown?.join() }
            runCatching { startJob?.cancelAndJoin() }
            runCatching { job?.cancelAndJoin() }
            finishTeardown()
        }
    }

    /** Runs after the capture loop has fully exited, so nothing else is using these resources. */
    private fun finishTeardown() {
        synchronized(channelsLock) {
            channels.forEach { channel ->
                channel.translationJob?.cancel()
                channel.stateJob?.cancel()
                runCatching { channel.transcriber.stop() }
                runCatching { channel.transcriber.release() }
                runCatching { channel.translation.release() }
            }
            channels.clear()
        }
        record = null
        decoder = 0L
        runCatching { repository.displayManager.setWalkieMode(false) }
        runCatching { repository.displayManager.stopNativeMode() }
        repository.connectedG1?.let { g1 ->
            teardownScope.launch { runCatching { g1.setMicEnabled(false) } }
        }
    }

    fun clearMessages() {
        messages = emptyList()
    }

    /**
     * Flips a single message bubble to the opposite side (left <-> right) and re-translates it
     * in place. Uses the losing recognizer's captured transcript ([Message.alternateOriginal]) when
     * available so a mis-arbitrated utterance can be fixed with one tap.
     */
    fun flipMessage(messageId: Long) {
        val current = messages.firstOrNull { it.id == messageId } ?: return
        if (current.isFlipping) return
        val newSideId = if (current.side == 0) 1 else 0
        val newSide = if (newSideId == 0) sideA else sideB
        val otherSide = if (newSideId == 0) sideB else sideA
        val newOriginal = current.alternateOriginal?.takeIf { it.isNotBlank() }
            ?: current.translated.takeIf { it.isNotBlank() && it != "Translating..." }
            ?: current.original
        val nextAlternate = current.original

        messages = messages.map { msg ->
            if (msg.id == messageId) {
                msg.copy(
                    side = newSideId,
                    languageCode = newSide.languageCode,
                    original = newOriginal,
                    translated = "Translating...",
                    alternateOriginal = nextAlternate,
                    isFlipping = true
                )
            } else msg
        }

        scope.launch(Dispatchers.IO) {
            val activeChannel = snapshotChannels().firstOrNull { it.side.id == newSideId }
            val translated = if (activeChannel != null) {
                activeChannel.translation.translateOneShot(
                    text = newOriginal,
                    sourceLang = newSide.languageCode,
                    targetLang = otherSide.languageCode
                )
            } else {
                val tempEngine = TranslationEngine(
                    apiKey = settings.apiKey.value,
                    scope = scope,
                    context = appContext,
                    mlKitManager = settings.mlKitTranslationManager
                ).apply {
                    model = newSide.translationModel
                    deepSeekApiKey = settings.deepSeekApiKey.value
                }
                try {
                    tempEngine.translateOneShot(
                        text = newOriginal,
                        sourceLang = newSide.languageCode,
                        targetLang = otherSide.languageCode
                    )
                } finally {
                    runCatching { tempEngine.release() }
                }
            }

            val finalText = translated?.takeIf { it.isNotBlank() } ?: newOriginal
            withContext(Dispatchers.Main) {
                messages = messages.map { msg ->
                    if (msg.id == messageId) {
                        msg.copy(translated = finalText, isFlipping = false)
                    } else msg
                }
            }
            if (newSideId == 1 && translated != null) {
                displayMutex.withLock {
                    runCatching {
                        repository.displayManager.showWalkieTranslation(
                            srcLang = newSide.languageCode,
                            dstLang = otherSide.languageCode,
                            text = finalText
                        )
                    }
                }
            }
        }
    }

    fun dispose() {
        stop()
        runCatching { languageIdentifier.close() }
        teardownScope.launch { languageClassifier.release() }
    }

    private fun submitFinal(side: Side, text: String) {
        if (text.isBlank()) return
        val mode = listenMode
        if (mode != ListenMode.AUTO) {
            // Pinned language: the user already chose the side, so no language arbitration is needed.
            if (mode.sideId != side.id) return
            scope.launch {
                arbiterMutex.withLock {
                    val now = System.currentTimeMillis()
                    lastWinnerSideId = side.id
                    lastWinnerAtMs = now
                    commitWinner(FinalCandidate(side.id, text, 1.0, now))
                }
            }
            return
        }
        scope.launch {
            // Short chunks give ML Kit too little to judge, so only longer ones can be rejected by it.
            val confidence = if (text.trim().length < 12) 0.5 else languageConfidence(text, side.languageCode)
            if (confidence < 0.45) {
                Log.i(TAG, "Dropped low-confidence ${side.languageCode} text: $text ($confidence)")
                return@launch
            }
            arbiterMutex.withLock {
                val now = System.currentTimeMillis()
                // If the opposite side just won an utterance less than 1.8 s ago, a late final
                // from the other recognizer on the same shared mic is almost always a cross-language
                // hallucination of that same speech — drop it instead of emitting a bogus second turn.
                if (lastWinnerSideId != -1 && lastWinnerSideId != side.id && (now - lastWinnerAtMs) < 1_800L) {
                    Log.i(TAG, "Dropped late cross-side echo from ${side.name} (${now - lastWinnerAtMs}ms after winner): $text")
                    return@withLock
                }
                synchronized(pendingFinalsLock) {
                    pendingFinals.removeAll { now - it.atMs > 2_000L }
                    pendingFinals.add(FinalCandidate(side.id, text, confidence, now))
                }
                // One decision per utterance. Later finals join the running job instead of restarting a
                // fixed timer, so the phrase is committed as soon as it can be, not a second later.
                if (arbitrationRunning) return@withLock
                arbitrationRunning = true
                arbitrationJob = scope.launch {
                    // Start the acoustic check right away (the utterance is already complete) so it
                    // runs while we wait for the other recognizer's final.
                    val classifierOn = languageClassifier.isAvailable()
                    val probsDeferred = if (classifierOn) {
                        async(Dispatchers.Default) {
                            detectingLanguage = true
                            try {
                                languageClassifier.classify(
                                    snapshotPcm(), 48_000, sides.map { it.languageCode }, LANGUAGE_BIAS, useTrainedHead
                                )
                            } finally {
                                detectingLanguage = false
                            }
                        }
                    } else null
                    // Wait for the other recognizer only briefly, and stop as soon as both finals are in.
                    val waitUntil = System.currentTimeMillis() + ARBITRATION_WAIT_MS
                    while (System.currentTimeMillis() < waitUntil &&
                        synchronized(pendingFinalsLock) { pendingFinals.map { it.sideId }.toSet().size } < 2
                    ) {
                        delay(25L)
                    }
                    val probsEarly = probsDeferred?.await()
                    arbiterMutex.withLock {
                        arbitrationRunning = false
                        val rawCandidates = synchronized(pendingFinalsLock) {
                            val snapshot = pendingFinals.toList()
                            pendingFinals.clear()
                            snapshot
                        }
                        if (rawCandidates.isEmpty()) return@withLock
                        val chunksBySide = rawCandidates.groupBy { it.sideId }
                        // One entry per side (its chunks joined) is what gets compared; the winning
                        // side's chunks are then committed one by one below.
                        val candidates = chunksBySide.map { (sideId, parts) ->
                            FinalCandidate(
                                sideId, parts.joinToString(" ") { it.text },
                                parts.maxOf { it.confidence }, parts.minOf { it.atMs }
                            )
                        }
                        val arbiterInputs = candidates.map { c ->
                            val lang = sides.firstOrNull { it.id == c.sideId }?.languageCode ?: ""
                            WalkieLanguageArbiter.Candidate(
                                sideId = c.sideId,
                                languageCode = lang,
                                text = c.text,
                                mlKitConfidence = c.confidence
                            )
                        }
                        val decision = WalkieLanguageArbiter.pickWinner(arbiterInputs)
                        var winnerCandidate = candidates.firstOrNull { it.sideId == decision?.winner?.sideId }
                            ?: candidates.firstOrNull()
                        var runnerUpText = decision?.runnerUp?.text

                        // Acoustic classifier first: it hears the audio, so a wrong-language recognizer
                        // hallucinating fluent text cannot fool it. Skipped when not installed.
                        var classifierDecided = false
                        if (classifierOn) {
                            // Restricted to the two configured languages, so it works for any pair.
                            val probs = probsEarly
                            val best = probs?.maxByOrNull { it.value }
                            Log.i(TAG, "Acoustic language probs: $probs")
                            if (best != null && best.value >= LID_CONFIDENCE) {
                                val spokenSide = sides.firstOrNull {
                                    it.languageCode.take(2).equals(best.key, true)
                                }
                                val match = candidates.firstOrNull { it.sideId == spokenSide?.id }
                                if (match == null) {
                                    // Confidently one configured language, but only the OTHER
                                    // recognizer produced text: a wrong-language hallucination.
                                    Log.i(TAG, "Dropped ${best.key}-mismatched candidate(s): ${candidates.map { it.text }}")
                                    status = "Listening on the shared microphone\u2026"
                                    return@withLock
                                }
                                winnerCandidate = match
                                runnerUpText = candidates.firstOrNull { it.sideId != match.sideId }?.text
                                classifierDecided = true
                            }
                        }

                        // Otherwise only spend an OpenAI Whisper round-trip when linguistic scores are close.
                        val margin = if (decision != null) decision.winnerScore - decision.runnerUpScore else 0.0
                        if (!classifierDecided && candidates.size >= 2 && margin < 0.25) {
                            val acousticLang = detectAudioLanguage()
                            if (acousticLang != null) {
                                Log.i(TAG, "Audio language tie-break: $acousticLang (margin=${"%.2f".format(margin)})")
                                val acousticMatch = candidates.firstOrNull {
                                    sides.firstOrNull { s -> s.id == it.sideId }
                                        ?.languageCode?.take(2)?.equals(acousticLang, true) == true
                                }
                                if (acousticMatch != null) {
                                    winnerCandidate = acousticMatch
                                    runnerUpText = candidates.firstOrNull { it.sideId != acousticMatch.sideId }?.text
                                }
                            }
                        }
                        if (winnerCandidate != null) {
                            lastWinnerSideId = winnerCandidate.sideId
                            lastWinnerAtMs = System.currentTimeMillis()
                            Log.i(
                                TAG,
                                "Arbiter scores: win=${"%.2f".format(decision?.winnerScore ?: 0.0)} " +
                                    "alt=${"%.2f".format(decision?.runnerUpScore ?: 0.0)}"
                            )
                            val winnerChunks = rawCandidates.filter { it.sideId == winnerCandidate.sideId }
                            winnerChunks.forEachIndexed { i, chunk ->
                                commitWinner(chunk, if (i == 0) runnerUpText else null)
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Acoustic language check: send the last few seconds of the shared mic to Whisper and use the
     * detected language to break close ties. Skips automatically if no OpenAI key is configured or
     * if the key already returned 401/429.
     */
    private suspend fun detectAudioLanguage(): String? {
        if (whisperArbiterDisabled) return null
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
                        if (response.code == 401 || response.code == 429) {
                            whisperArbiterDisabled = true
                        }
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

    private fun commitWinner(winner: FinalCandidate, runnerUpText: String? = null) {
        val side = sides.firstOrNull { it.id == winner.sideId } ?: return
        val other = sides.firstOrNull { it.id != winner.sideId } ?: return
        val channel = channels.firstOrNull { it.side.id == winner.sideId }
        val otherChannel = channels.firstOrNull { it.side.id == other.id }
        // Snapshot the losing side's transcript before clearLive() wipes it so tapping the bubble
        // can flip to the other language cleanly.
        val capturedAlt = runnerUpText?.trim()?.takeIf { it.isNotEmpty() }
            ?: otherChannel?.transcriber?.partialTranscript?.value?.trim()?.takeIf { it.isNotEmpty() }
        if (capturedAlt != null) {
            synchronized(pendingAlternatesLock) {
                if (pendingAlternates.size > 64) pendingAlternates.clear()
                pendingAlternates["${winner.sideId}|${winner.text.trim()}"] = capturedAlt
            }
        }
        channel?.translation?.queueTranslation(
            text = winner.text,
            sourceLang = side.languageCode,
            targetLang = other.languageCode
        )
        // Cut the losing side's in-progress utterance so overlapping speakers do not both
        // produce a translation from the same mixed audio.
        otherChannel?.transcriber?.clearLive()
        otherChannel?.stabilizer?.clear()
        // The winner keeps its live text: it may hold the unfinished rest of a long utterance.
        // Next utterance's language check should hear only audio from after this one.
        clearPcmHistory()
        status = "${side.name} speaking\u2026"
        Log.i(
            TAG,
            "Arbiter picked ${side.name} (${side.languageCode}) conf=${winner.confidence}: ${winner.text}"
        )
    }

    private suspend fun languageConfidence(text: String, expected: String): Double =
        suspendCancellableCoroutine { cont ->
            // One shared client: creating a LanguageIdentification per final phrase leaked a
            // model handle every turn.
            languageIdentifier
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

    /**
     * The 1:1 offline bundle this side should run, or null when it is not on the offline path.
     *
     * A stored value is normally a concrete spec name. `"Local Offline (ONNX)"` is the picker label
     * older builds persisted before the label was resolved to a spec, so it is resolved by language
     * here — otherwise Spanish/Thai would silently fall through to the cloud engine.
     */
    private fun offlineSpecFor(side: Side): ZipformerModelSpec? =
        ZipformerModelSpec.findByModelName(side.asrModel)
            ?: if (side.asrModel == SettingsViewModel.MODEL_LOCAL_OFFLINE) {
                ZipformerModelSpec.ALL.firstOrNull { it.languageCode == side.languageCode }
            } else {
                null
            }

    private fun createTranscriber(side: Side): TranscriberEngine {
        val spec = offlineSpecFor(side)
        return when {
            spec != null -> SherpaZipformerThaiTranscriber(scope, appContext, spec)
            side.asrModel.startsWith("Native", ignoreCase = true) ->
                NativeSpeechTranscriber(scope, appContext)
            else -> CloudWhisperTranscriber(scope, settings.apiKey.value)
        }
    }
}

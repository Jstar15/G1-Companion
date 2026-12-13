package com.jstar.g1companion.transcribe

import android.content.Context
import android.util.Log
import com.jstar.g1companion.audio.SileroVadHelper
import com.jstar.g1companion.download.ZipformerModelSpec
import com.jstar.g1companion.utils.WhisperTranscriptFilter
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs

/**
 * 100% on-device offline speech-to-text engine driven by sherpa-onnx.
 *
 * Despite the historical class name (it started as Thai-only), this is the generic offline
 * engine: the bundled [spec] decides which ONNX transducer runs.
 *  - Thai  -> `sherpa-onnx-zipformer-thai-2024-06-20` (INT8, ~150 MB, `zipformer`)
 *  - English -> `sherpa-onnx-nemo-parakeet-unified-en-0.6b-int8-non-streaming` (`nemo_transducer`)
 *
 * Accepts 48 kHz 16-bit mono PCM (matching LiveTranscriptionService), downsamples 3:1 to 16 kHz,
 * segments spoken utterances with pre-roll + silence hangover, and decodes off the audio thread.
 */
class SherpaZipformerThaiTranscriber(
    private val scope: CoroutineScope,
    private val context: Context,
    private val spec: ZipformerModelSpec = ZipformerModelSpec.THAI
) : TranscriberEngine {

    companion object {
        private const val TAG = "ZipformerThai"
        private const val MAX_PARTIAL_TRANSCRIPT_CHARS = 4_000
        private const val SAMPLE_RATE_16K = 16_000
        private const val VAD_THRESHOLD = 0.45f
        private const val PRE_ROLL_SAMPLES = 4_000        // 250 ms
        private const val SILENCE_HANGOVER_SAMPLES = 5_600 // 350 ms (snappy Thai clause boundary)
        private const val MIN_UTTERANCE_SAMPLES = 7_200    // 450 ms total buffered (pre-roll + speech + hangover)
        private const val MIN_ACTIVE_SPEECH_SAMPLES = 2_880 // 180 ms of actual Silero speech (blocks silence "Hello" hallucinations)
        private const val MIN_PEAK_SILERO_PROB = 0.60f     // Require confident speech peak before decoding
        private const val MAX_UTTERANCE_SAMPLES = 160_000  // 10.0 s cap (fewer mid-clause cuts on continuous speech)
        // Level floor for decoding a segment. This used to be 0.004f (~-48 dBFS) and was an
        // UNCONDITIONAL drop: quiet-but-real speech below it never reached the decoder and simply
        // vanished as deletions. The floor is now a soft one - a quiet segment still decodes when
        // Silero saw genuine speech in it (see shouldDecodeSegment).
        private const val MIN_UTTERANCE_RMS = 0.0015f      // ~-56 dBFS absolute safety net
        // Zipformer-Thai's top prior hallucinations on drama BGM / ambient murmur:
        // only allow these lone phrases when Silero confidence & loudness are unmistakably real speech.
        private val THAI_HALLUCINATION_PRIORS = setOf(
            "สวัสดีครับ", "สวัสดีค่ะ", "สวัสดี", "อืม", "เอ่อ", "อ่า"
        )
        private const val HALLUCINATION_GUARD_MIN_RMS = 0.025f        // ~-32 dBFS post-AGC
        private const val HALLUCINATION_GUARD_MIN_SILERO = 0.85f
        private const val HALLUCINATION_GUARD_MIN_ACTIVE_SAMPLES = 4_000 // 250 ms active speech

        /**
         * Should this segment be handed to the decoder?
         *
         * A loud segment always decodes. A quiet one (below [MIN_UTTERANCE_RMS]) still decodes when
         * Silero saw at least [MIN_ACTIVE_SPEECH_SAMPLES] of real speech - being quiet is not the
         * same as being noise, and the old absolute floor was silently deleting soft speech.
         * Pure function so the quiet-speech rule is unit tested without an Android runtime.
         */
        internal fun shouldDecodeSegment(rms: Float, activeSpeechSamples: Int): Boolean =
            rms >= MIN_UTTERANCE_RMS || activeSpeechSamples >= MIN_ACTIVE_SPEECH_SAMPLES
    }

    override var onFinalPhrase: ((String) -> Unit)? = null
    override var apiKey: String = ""
    override var sourceLanguage: String = spec.languageCode
    override var vadSensitivity: String = "NORMAL"
    override var isCloudVadEnabled: Boolean = false
    override var model: String = spec.modelName
    override val shouldBypassNoiseReduction: Boolean = false

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _isLocalInitializing = MutableStateFlow(false)
    override val isLocalInitializing: StateFlow<Boolean> = _isLocalInitializing.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    override val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    override val error: StateFlow<String?> = _error.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    override val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val stateLock = Any()
    private val transcriptLock = Any()
    private val vadLock = Any()

    private data class QueuedUtterance(
        val samples16k: FloatArray,
        val activeSpeechSamples: Int,
        val maxSileroProb: Float
    )

    @Volatile private var recognizer: OfflineRecognizer? = null
    @Volatile private var isRunning = false
    private var sileroVad: SileroVadHelper? = null

    // Debug capture (Dev Mode): if <external files>/audio_lab/DUMP exists when start() runs, write
    // the exact 16 kHz PCM handed to the recognizer plus the per-chunk Silero prob. Lets the Python
    // mirror be diffed against the real device chain instead of inferred from Kotlin source.
    private var dumpPcm: java.io.FileOutputStream? = null
    private var dumpProb: java.io.BufferedWriter? = null
    private var dumpChunks = 0
    private var decodeChannel: Channel<QueuedUtterance>? = null
    private var decodeJob: Job? = null

    /**
     * Held while a segment is being decoded and while the native recognizer is released.
     * `release()` cannot join [decodeJob], so without this a release could free the recognizer
     * while `rec.decode()` was still inside it.
     */
    private val decodeLock = ReentrantLock()

    // Pre-init PCM buffer so speech spoken during the ~2-4s ONNX model load is never lost
    private val initBufferLock = Any()
    private val pendingInitFrames = ArrayDeque<ByteArray>()
    private val maxPendingInitFrames = 50 // ~5.0s @ 100ms/frame

    // Utterance segmentation state (protected by vadLock)
    private val preRollRing = FloatArray(PRE_ROLL_SAMPLES)
    private var preRollPos = 0
    private var preRollCount = 0
    private var speechBuffer = FloatArray(MAX_UTTERANCE_SAMPLES + 4_800)
    private var speechLen = 0
    private var activeSpeechSamples = 0
    private var maxSileroProb = 0f
    private var inSpeech = false
    private var trailingSilenceSamples = 0

    override fun start() {
        synchronized(stateLock) {
            if (isRunning) return
            isRunning = true
        }
        _error.value = null
        _isLocalInitializing.value = true

        runCatching {
            val dir = java.io.File(context.getExternalFilesDir(null), "audio_lab")
            if (java.io.File(dir, "DUMP").exists()) {
                dumpPcm = java.io.FileOutputStream(java.io.File(dir, "zipformer_in_16k.raw"))
                dumpProb = java.io.File(dir, "zipformer_probs.csv").bufferedWriter()
                dumpProb?.write("chunk,prob\n")
                dumpChunks = 0
                Log.i(TAG, "DUMP enabled -> ${dir.absolutePath}")
            }
        }.onFailure { Log.w(TAG, "dump init failed", it) }

        val channel = Channel<QueuedUtterance>(capacity = 12)
        decodeChannel = channel

        decodeJob = scope.launch(Dispatchers.Default) {
            try {
                val bundle = ZipformerModelSpec.resolveBundle(context, spec)
                if (bundle == null) {
                    _error.value = "${spec.modelName} model not downloaded. Open Models page to download (${spec.estimatedSizeLabel})."
                    _isLocalInitializing.value = false
                    _isConnected.value = false
                    isRunning = false
                    return@launch
                }

                if (recognizer == null) {
                    // NeMo Parakeet is a TDT transducer: sherpa-onnx only supports greedy search for
                    // `nemo_transducer`, so beam-search knobs stay on the Zipformer path only.
                    val isNemoTransducer = spec.modelType == "nemo_transducer"
                    val config = OfflineRecognizerConfig(
                        featConfig = FeatureConfig(sampleRate = SAMPLE_RATE_16K, featureDim = 80),
                        modelConfig = OfflineModelConfig(
                            transducer = OfflineTransducerModelConfig(
                                encoder = bundle.encoder.absolutePath,
                                decoder = bundle.decoder.absolutePath,
                                joiner = bundle.joiner.absolutePath
                            ),
                            tokens = bundle.tokens.absolutePath,
                            numThreads = 4,
                            provider = "cpu",
                            debug = false,
                            modelType = spec.modelType
                        ),
                        decodingMethod = if (isNemoTransducer) "greedy_search" else "modified_beam_search",
                        maxActivePaths = 4,
                        blankPenalty = 0.5f
                    )
                    val created = OfflineRecognizer(assetManager = null, config = config)
                    // The model load takes seconds; release() can run while it is in flight (the
                    // user leaves the screen) and a competing start() may already have published a
                    // recognizer. Publishing under decodeLock after re-checking both conditions is
                    // what makes that safe: either this instance is used, or it is freed here
                    // instead of leaking a native model nobody will ever release.
                    decodeLock.withLock {
                        val alreadyLoaded = recognizer != null
                        if (!isRunning || alreadyLoaded) {
                            Log.i(
                                TAG,
                                "Discarding a freshly loaded ${spec.modelName} " +
                                    "(running=$isRunning, alreadyLoaded=$alreadyLoaded)"
                            )
                            runCatching { created.release() }
                            if (!alreadyLoaded) {
                                _isLocalInitializing.value = false
                                _isConnected.value = false
                            }
                            return@launch
                        }
                        recognizer = created
                    }
                    Log.i(TAG, "Initialized ${spec.modelName} (${spec.modelType}) from ${bundle.dir.absolutePath}")
                }

                synchronized(vadLock) {
                    if (sileroVad == null) {
                        sileroVad = SileroVadHelper(context)
                    } else {
                        sileroVad?.reset()
                    }
                    resetSegmentationLocked()
                }

                _isLocalInitializing.value = false

                // Drain the cold-start buffer BEFORE declaring the engine connected. Marking it
                // connected first let a live frame slip in front of audio that had arrived while
                // the model was loading, which scrambled the utterance order irrecoverably.
                drainPendingInitFrames()
                _isConnected.value = true
                // Pick up anything that arrived in the window between the drain and the flag.
                drainPendingInitFrames()

                for (utterance in channel) {
                    decodeAndEmit(utterance)
                }
            } catch (e: Exception) {
                Log.e(TAG, "${spec.modelName} engine failed", e)
                _error.value = "${spec.modelName} error: ${e.message}"
                _isLocalInitializing.value = false
                _isConnected.value = false
                isRunning = false
            }
        }
    }

    override fun sendAudio(pcm: ByteArray) {
        if (!isRunning || pcm.size < 6) return
        if (!_isConnected.value) {
            synchronized(initBufferLock) {
                if (pendingInitFrames.size >= maxPendingInitFrames) {
                    pendingInitFrames.removeFirst()
                }
                pendingInitFrames.addLast(pcm.copyOf())
            }
            return
        }
        processFrame(pcm)
    }

    /** Replays the cold-start buffer through the normal segmentation path. */
    private fun drainPendingInitFrames(maxPasses: Int = 4) {
        repeat(maxPasses) {
            val buffered = synchronized(initBufferLock) {
                val copy = pendingInitFrames.toList()
                pendingInitFrames.clear()
                copy
            }
            if (buffered.isEmpty()) return
            for (frame in buffered) {
                if (!isRunning) return
                processFrame(frame)
            }
        }
    }

    private fun processFrame(pcm: ByteArray) {
        // Downsample 48 kHz mono 16-bit PCM -> 16 kHz float32 (3:1 averaging)
        val totalShorts = pcm.size / 2
        val outLen = totalShorts / 3
        if (outLen <= 0) return

        val samples16k = FloatArray(outLen)
        var peak = 0f
        for (i in 0 until outLen) {
            val baseByte = i * 6
            val s0 = ((pcm[baseByte + 1].toInt() shl 8) or (pcm[baseByte].toInt() and 0xFF)).toShort().toInt()
            val s1 = ((pcm[baseByte + 3].toInt() shl 8) or (pcm[baseByte + 2].toInt() and 0xFF)).toShort().toInt()
            val s2 = ((pcm[baseByte + 5].toInt() shl 8) or (pcm[baseByte + 4].toInt() and 0xFF)).toShort().toInt()
            val v = (s0 + s1 + s2) / (3f * 32768f)
            samples16k[i] = v
            val a = abs(v)
            if (a > peak) peak = a
        }
        _amplitude.value = peak

        dumpPcm?.let { out ->
            val buf = ByteArray(outLen * 2)
            for (i in 0 until outLen) {
                val v = (samples16k[i].coerceIn(-1f, 1f) * 32767f).toInt()
                buf[i * 2] = (v and 0xFF).toByte()
                buf[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
            }
            runCatching { out.write(buf) }
        }

        val utteranceToQueue: QueuedUtterance? = synchronized(vadLock) {
            val prob = sileroVad?.process16k(samples16k) ?: 1.0f
            dumpProb?.let { w -> runCatching { w.write("${dumpChunks++},$prob\n") } }
            val isSpeechFrame = prob >= VAD_THRESHOLD

            if (!inSpeech) {
                if (isSpeechFrame) {
                    inSpeech = true
                    trailingSilenceSamples = 0
                    speechLen = 0
                    activeSpeechSamples = samples16k.size
                    maxSileroProb = prob
                    copyPreRollIntoSpeechLocked()
                    appendSpeechLocked(samples16k)
                } else {
                    pushPreRollLocked(samples16k)
                }
                null
            } else {
                appendSpeechLocked(samples16k)
                if (prob > maxSileroProb) maxSileroProb = prob
                if (isSpeechFrame) {
                    trailingSilenceSamples = 0
                    activeSpeechSamples += samples16k.size
                } else {
                    trailingSilenceSamples += samples16k.size
                }

                if (trailingSilenceSamples >= SILENCE_HANGOVER_SAMPLES || speechLen >= MAX_UTTERANCE_SAMPLES) {
                    extractSpeechLocked()
                } else {
                    null
                }
            }
        }

        if (utteranceToQueue != null) {
            decodeChannel?.trySend(utteranceToQueue)
        }
    }

    override fun commitAudio() {        val pending: QueuedUtterance? = synchronized(vadLock) {
            if (inSpeech && speechLen >= MIN_UTTERANCE_SAMPLES) {
                extractSpeechLocked()
            } else {
                resetSegmentationLocked()
                null
            }
        }
        if (pending != null) {
            decodeChannel?.trySend(pending)
        }
    }

    private fun decodeAndEmit(utterance: QueuedUtterance) {
        // Serialised against release() so the native recognizer cannot be freed mid-decode.
        decodeLock.withLock {
            val rec = recognizer ?: return
            decodeWith(rec, utterance)
        }
    }

    private fun decodeWith(rec: OfflineRecognizer, utterance: QueuedUtterance) {
        val samples16k = utterance.samples16k
        if (samples16k.size < MIN_UTTERANCE_SAMPLES) return
        var sumSq = 0.0
        for (s in samples16k) sumSq += (s * s).toDouble()
        val rms = kotlin.math.sqrt(sumSq / samples16k.size).toFloat()
        if (!shouldDecodeSegment(rms, utterance.activeSpeechSamples)) {
            Log.d(
                TAG,
                "Dropped quiet segment without speech evidence (rms=%.4f, activeMs=%d)"
                    .format(rms, utterance.activeSpeechSamples / 16)
            )
            return
        }
        val stream = rec.createStream()
        try {
            stream.acceptWaveform(samples16k, SAMPLE_RATE_16K)
            rec.decode(stream)
            val rawText = rec.getResult(stream).text
            val text = (if (spec.normalizeThaiSaraAm) rawText.replace("\u0e4d\u0e32", "\u0e33") else rawText).trim()
            if (text in THAI_HALLUCINATION_PRIORS &&
                (rms < HALLUCINATION_GUARD_MIN_RMS ||
                    utterance.maxSileroProb < HALLUCINATION_GUARD_MIN_SILERO ||
                    utterance.activeSpeechSamples < HALLUCINATION_GUARD_MIN_ACTIVE_SAMPLES)
            ) {
                Log.d(
                    TAG,
                    "Dropped low-confidence prior '$text' (rms=%.4f, silero=%.2f, activeMs=%d)"
                        .format(rms, utterance.maxSileroProb, utterance.activeSpeechSamples / 16)
                )
                return
            }
            if (text.isNotEmpty() && WhisperTranscriptFilter.isUseful(text)) {
                appendTranscript(text)
                onFinalPhrase?.invoke(text)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Decode failed", e)
        } finally {
            stream.release()
        }
    }

    private fun appendTranscript(text: String) {
        synchronized(transcriptLock) {
            val current = _partialTranscript.value
            val separator = if (current.isEmpty() || current.endsWith(" ")) "" else " "
            _partialTranscript.value = WhisperTranscriptFilter.trimToMaxLength(
                current + separator + text,
                MAX_PARTIAL_TRANSCRIPT_CHARS
            )
        }
    }

    override fun updateLiveText(newText: String) {
        synchronized(transcriptLock) {
            _partialTranscript.value = WhisperTranscriptFilter.trimToMaxLength(
                newText,
                MAX_PARTIAL_TRANSCRIPT_CHARS
            )
        }
    }

    override fun clearLive() {
        _partialTranscript.value = ""
    }

    override fun stop() {
        synchronized(stateLock) {
            if (!isRunning) return
            isRunning = false
        }
        commitAudio()
        decodeChannel?.close()
        decodeChannel = null
        _isConnected.value = false
        _isLocalInitializing.value = false
        synchronized(initBufferLock) {
            pendingInitFrames.clear()
        }
        synchronized(vadLock) {
            resetSegmentationLocked()
        }
        runCatching { dumpPcm?.flush(); dumpPcm?.close() }
        runCatching { dumpProb?.flush(); dumpProb?.close() }
        dumpPcm = null
        dumpProb = null
    }

    override fun release() {
        stop()
        decodeJob?.cancel()
        decodeJob = null
        synchronized(vadLock) {
            sileroVad?.release()
            sileroVad = null
        }
        // Wait for any in-flight decode before freeing the native recognizer. This is what
        // decodeJob.cancelAndJoin() would do, but release() cannot suspend.
        decodeLock.withLock {
            try {
                recognizer?.release()
            } catch (_: Exception) {
            }
            recognizer = null
        }
    }

    private fun resetSegmentationLocked() {
        preRollPos = 0
        preRollCount = 0
        speechLen = 0
        activeSpeechSamples = 0
        maxSileroProb = 0f
        inSpeech = false
        trailingSilenceSamples = 0
    }

    private fun pushPreRollLocked(samples: FloatArray) {
        for (v in samples) {
            preRollRing[preRollPos] = v
            preRollPos = (preRollPos + 1) % preRollRing.size
            if (preRollCount < preRollRing.size) preRollCount++
        }
    }

    private fun copyPreRollIntoSpeechLocked() {
        if (preRollCount <= 0) return
        val start = (preRollPos - preRollCount + preRollRing.size) % preRollRing.size
        val firstPart = (preRollRing.size - start).coerceAtMost(preRollCount)
        System.arraycopy(preRollRing, start, speechBuffer, 0, firstPart)
        val secondPart = preRollCount - firstPart
        if (secondPart > 0) {
            System.arraycopy(preRollRing, 0, speechBuffer, firstPart, secondPart)
        }
        speechLen = preRollCount
        preRollCount = 0
        preRollPos = 0
    }

    private fun appendSpeechLocked(samples: FloatArray) {
        val needed = speechLen + samples.size
        if (needed > speechBuffer.size) {
            speechBuffer = speechBuffer.copyOf(needed.coerceAtLeast(speechBuffer.size * 2))
        }
        System.arraycopy(samples, 0, speechBuffer, speechLen, samples.size)
        speechLen += samples.size
    }

    private fun extractSpeechLocked(): QueuedUtterance? {
        val len = speechLen
        val valid = len >= MIN_UTTERANCE_SAMPLES &&
            activeSpeechSamples >= MIN_ACTIVE_SPEECH_SAMPLES &&
            maxSileroProb >= MIN_PEAK_SILERO_PROB
        val out = if (valid) {
            QueuedUtterance(
                samples16k = speechBuffer.copyOf(len),
                activeSpeechSamples = activeSpeechSamples,
                maxSileroProb = maxSileroProb
            )
        } else null
        resetSegmentationLocked()
        return out
    }
}

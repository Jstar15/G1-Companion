package com.jstar.g1companion.transcribe

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.jstar.g1companion.utils.WhisperTranscriptFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

class NativeSpeechTranscriber(
    private val scope: CoroutineScope,
    private val context: Context,
    private val allowExternalAudioPipe: Boolean = true
) : TranscriberEngine {

    companion object {
        private const val TAG = "NativeSpeechTranscribe"
        private const val SAMPLE_RATE = 48_000
        private const val MAX_PARTIAL_TRANSCRIPT_CHARS = 4_000

        /** A recognizer that fails this many times in a row is treated as permanently broken. */
        private const val MAX_ERROR_RESTARTS = 10

        /**
         * Detects when Google SODA (`AMBIENT_CONTINUOUS` / `DICTATION_MODE`) resets its partial
         * buffer to a brand-new utterance after a pause without emitting `onResults()`.
         * Avoids matching short common words (e.g. "and", "the", "there") anywhere inside a long
         * `prev`, which previously caused SODA's next English sentence to overwrite `prev` silently.
         */
        internal fun shouldCommitPreviousPartial(prevRaw: String, nextRaw: String): Boolean {
            val prev = prevRaw.trim()
            val next = nextRaw.trim()
            if (prev.length < 4 || next.length < 2) return false

            // If SODA's partial buffer collapses from a long utterance (>=20 chars) to <=1/3 its length,
            // it unambiguously started a new sentence (even if both sentences open with "and"/"the"/"I").
            if (prev.length >= 20 && next.length * 3 <= prev.length) return true

            val prefixLen = minOf(3, prev.length, next.length)
            if (prev.regionMatches(0, next, 0, prefixLen, ignoreCase = true)) return false
            if (next.startsWith(prev, ignoreCase = true) || prev.startsWith(next, ignoreCase = true)) {
                return false
            }

            // Allow minor first-word revisions ("Uh hello world" -> "Hello world") only when `next`
            // is comparable in length to `prev` and shares an opening word near the start.
            if (next.length * 2 >= prev.length) {
                val prevHead = prev.take(minOf(24, prev.length))
                val nextHead = next.take(minOf(24, next.length))
                val prevWords = prevHead.split(Regex("\\s+")).filter { it.length >= 3 }.take(3)
                val nextWords = nextHead.split(Regex("\\s+")).filter { it.length >= 3 }.take(3)
                if (prevWords.any { pw -> nextWords.any { nw -> pw.equals(nw, ignoreCase = true) } }) {
                    return false
                }
            }
            return true
        }

        internal fun stripCommittedPrefix(rawText: String, prefix: String): String {
            if (prefix.isEmpty()) return rawText
            val trimmedPrefix = prefix.trim()
            val trimmedRaw = rawText.trim()

            if (trimmedRaw.startsWith(trimmedPrefix, ignoreCase = true)) {
                return trimmedRaw.substring(trimmedPrefix.length).trimStart()
            }

            // Tail-anchor match: if recognizer revised a word inside `prefix`, anchor near the
            // expected prefix end instead of re-emitting the whole prefix.
            val prefixWords = trimmedPrefix.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val anchors = buildList {
                if (prefixWords.size >= 2) {
                    val twoWord = "${prefixWords[prefixWords.size - 2]} ${prefixWords.last()}"
                    if (twoWord.length >= 5) add(twoWord to 0)
                }
                if (prefixWords.isNotEmpty() && prefixWords.last().length >= 4) {
                    val minStart = (trimmedPrefix.length - 14).coerceAtLeast(1)
                    add(prefixWords.last() to minStart)
                }
            }
            for ((anchor, minIdx) in anchors) {
                val searchLimit = (trimmedPrefix.length + 24).coerceAtMost(trimmedRaw.length)
                if (minIdx >= searchLimit) continue
                val idx = trimmedRaw.indexOf(anchor, startIndex = minIdx, ignoreCase = true)
                if (idx in minIdx until searchLimit) {
                    val afterAnchor = idx + anchor.length
                    val atWordStart = idx == 0 || trimmedRaw[idx - 1].isWhitespace()
                    val atWordEnd = afterAnchor == trimmedRaw.length || trimmedRaw[afterAnchor].isWhitespace()
                    if (atWordStart && atWordEnd) {
                        return trimmedRaw.substring(afterAnchor).trimStart()
                    }
                }
            }

            // Fuzzy suffix match: if recognizer dropped leading words
            var current = trimmedPrefix
            while (current.contains(" ")) {
                current = current.substring(current.indexOf(' ') + 1).trim()
                if (current.isNotEmpty() && trimmedRaw.startsWith(current, ignoreCase = true)) {
                    return trimmedRaw.substring(current.length).trimStart()
                }
            }

            // Space-less scripts (Thai, CJK) have no words to anchor on, so every branch above is a
            // no-op for them and the committed text was re-emitted in full. Match on characters.
            if (!trimmedPrefix.contains(' ') && !trimmedRaw.contains(' ')) {
                val maxLen = minOf(trimmedPrefix.length, trimmedRaw.length)
                var common = 0
                while (common < maxLen && trimmedPrefix[common].equals(trimmedRaw[common], ignoreCase = true)) {
                    common++
                }
                if (common == trimmedPrefix.length) {
                    return trimmedRaw.substring(common).trimStart()
                }
                // The recognizer revised the tail of the committed text: strip its longest suffix
                // that this utterance still opens with.
                for (len in (trimmedPrefix.length - 1) downTo MIN_SCRIPT_PREFIX_CHARS) {
                    if (trimmedRaw.startsWith(trimmedPrefix.takeLast(len), ignoreCase = true)) {
                        return trimmedRaw.substring(len).trimStart()
                    }
                }
            }
            return rawText
        }

        /** Shortest space-less prefix worth stripping; below this it is likely a coincidental match. */
        private const val MIN_SCRIPT_PREFIX_CHARS = 4
    }

    override var apiKey: String = ""
    override var vadSensitivity: String = "NORMAL"
    override var isCloudVadEnabled: Boolean = true
    override var model: String = "Native (Android)"
    override var onFinalPhrase: ((String) -> Unit)? = null

    override var sourceLanguage: String = "th"
        set(value) {
            if (field != value) {
                field = value
                if (_isConnected.value) {
                    restartListening()
                }
            }
        }

    @Volatile private var pipeRejectedByDevice = false
    /** Consecutive onError restarts, used for backoff; reset whenever the recognizer produces text. */
    @Volatile private var consecutiveErrorRestarts = 0
    /** Android 13+ (API 33+) supports feeding processed 16kHz PCM directly via EXTRA_AUDIO_SOURCE pipe. */
    val useExternalAudioPipe: Boolean
        get() = allowExternalAudioPipe && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !pipeRejectedByDevice

    override val shouldBypassNoiseReduction: Boolean
        get() = !useExternalAudioPipe

    private val _isConnected = MutableStateFlow(false)
    override val isConnected = _isConnected.asStateFlow()

    private val _isLocalInitializing = MutableStateFlow(false)
    override val isLocalInitializing = _isLocalInitializing.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    override val partialTranscript = _partialTranscript.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    override val error = _error.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    override val amplitude = _amplitude.asStateFlow()
    @Volatile private var smoothedAmplitude = 0f

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    @Volatile private var isListening = false

    private var audioManager: AudioManager? = null

    private val transcriptLock = Any()
    @Volatile private var committedPrefix = ""

    private val pipeLock = Any()
    private var pipeOut: OutputStream? = null
    private var pipeReadFd: ParcelFileDescriptor? = null
    private val pcmQueue = ArrayBlockingQueue<ByteArray>(32)
    private var pipeWriterJob: Job? = null
    private var decimatePhase = 0
    private var decimateSum = 0

    init {
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    private fun mapToBcp47(langCode: String): String {
        val code = langCode.lowercase().take(2)
        return when (code) {
            "ar" -> "ar-SA"
            "bn" -> "bn-IN"
            "my" -> "my-MM"
            "zh" -> "zh-CN"
            "cs" -> "cs-CZ"
            "da" -> "da-DK"
            "nl" -> "nl-NL"
            "en" -> "en-US"
            "fi" -> "fi-FI"
            "fr" -> "fr-FR"
            "de" -> "de-DE"
            "el" -> "el-GR"
            "gu" -> "gu-IN"
            "he" -> "he-IL"
            "hi" -> "hi-IN"
            "hu" -> "hu-HU"
            "id" -> "id-ID"
            "it" -> "it-IT"
            "ja" -> "ja-JP"
            "kn" -> "kn-IN"
            "km" -> "km-KH"
            "ko" -> "ko-KR"
            "lo" -> "lo-LA"
            "ms" -> "ms-MY"
            "ml" -> "ml-IN"
            "mr" -> "mr-IN"
            "ne" -> "ne-NP"
            "no" -> "no-NO"
            "pa" -> "pa-IN"
            "pl" -> "pl-PL"
            "pt" -> "pt-BR"
            "ro" -> "ro-RO"
            "ru" -> "ru-RU"
            "es" -> "es-ES"
            "sv" -> "sv-SE"
            "tl" -> "tl-PH"
            "ta" -> "ta-IN"
            "te" -> "te-IN"
            "th" -> "th-TH"
            "tr" -> "tr-TR"
            "uk" -> "uk-UA"
            "ur" -> "ur-PK"
            "vi" -> "vi-VN"
            else -> Locale.forLanguageTag(langCode).toLanguageTag().ifEmpty { langCode }
        }
    }

    private fun muteSystemChimes(mute: Boolean) {
        try {
            val am = audioManager ?: return
            // Alarms and the ringer are deliberately NOT muted: the user's wake-up alarm or an
            // incoming call used to be silenced for as long as a transcription session ran.
            val streams = intArrayOf(
                AudioManager.STREAM_SYSTEM,
                AudioManager.STREAM_NOTIFICATION
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val flag = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
                for (stream in streams) {
                    am.adjustStreamVolume(stream, flag, 0)
                }
            } else {
                @Suppress("DEPRECATION")
                for (stream in streams) {
                    am.setStreamMute(stream, mute)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to toggle system sound mute", e)
        }
    }

    override fun start() {
        mainHandler.post {
            if (isListening) return@post

            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                _error.value = "Native Speech Recognition is not available on this device."
                Log.e(TAG, "SpeechRecognizer not available")
                return@post
            }

            try {
                muteSystemChimes(true)
                initSpeechRecognizer()
                isListening = true
                _isConnected.value = true
                _error.value = null

                if (useExternalAudioPipe) {
                    startPipeWriter()
                }
                startListeningIntent()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start NativeSpeechTranscriber", e)
                _error.value = "Failed to start native speech recognizer: ${e.message}"
                stopInternal()
            }
        }
    }

    private fun initSpeechRecognizer() {
        destroySpeechRecognizer()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context)
        speechRecognizer?.setRecognitionListener(createRecognitionListener())
    }

    private fun startListeningIntent() {
        val recognizer = speechRecognizer ?: return
        val bcp47 = mapToBcp47(sourceLanguage)
        synchronized(transcriptLock) {
            committedPrefix = ""
        }
        smoothedAmplitude = 0f
        _amplitude.value = 0f

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, bcp47)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, bcp47)
            putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", arrayOf(bcp47))
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 30_000)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3_000)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3_000)
            putExtra("android.speech.extra.DICTATION_MODE", true)
            putExtra("android.speech.extra.SILENT_MODE", true)

            if (useExternalAudioPipe && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val readFd = openFreshAudioPipe()
                if (readFd != null) {
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readFd)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000)
                }
            }
        }

        // Keep pipeReadFd open until closeAudioPipe() — startListening() binds asynchronously!
        recognizer.startListening(intent)
        Log.i(TAG, "Native SpeechRecognizer started listening with language $bcp47 (externalPipe=$useExternalAudioPipe)")
    }

    private fun createRecognitionListener(): RecognitionListener {
        return object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                Log.d(TAG, "onReadyForSpeech")
            }

            override fun onBeginningOfSpeech() {
                Log.d(TAG, "onBeginningOfSpeech")
            }

            override fun onRmsChanged(rmsdB: Float) {
                val norm = ((rmsdB + 2f) / 10f).coerceIn(0f, 1f)
                val alpha = 0.25f
                smoothedAmplitude = alpha * norm + (1f - alpha) * smoothedAmplitude
                _amplitude.value = smoothedAmplitude
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                Log.d(TAG, "onEndOfSpeech")
            }

            override fun onError(error: Int) {
                Log.w(TAG, "SpeechRecognizer error code: $error (externalPipe=$useExternalAudioPipe)")
                if (isListening && useExternalAudioPipe && (error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_AUDIO)) {
                    Log.w(TAG, "EXTRA_AUDIO_SOURCE rejected by device recognizer (err=$error) — falling back to standard mic")
                    pipeRejectedByDevice = true
                    pipeWriterJob?.cancel()
                    pipeWriterJob = null
                    pcmQueue.clear()
                    closeAudioPipe()
                    mainHandler.postDelayed({
                        if (isListening) {
                            runCatching {
                                initSpeechRecognizer()
                                startListeningIntent()
                            }
                        }
                    }, 150)
                    return
                }
                if (isListening) {
                    // ERROR_CLIENT used to be skipped entirely, leaving a dead recognizer while
                    // isListening stayed true: transcription stopped silently and the UI still
                    // showed "listening". Restart for every error, with a short exponential
                    // backoff so a permanently broken recognizer cannot spin at 10 Hz.
                    consecutiveErrorRestarts++
                    if (consecutiveErrorRestarts > MAX_ERROR_RESTARTS) {
                        // A recognizer that keeps failing is not going to recover; stop instead of
                        // retrying forever and burning battery.
                        Log.e(TAG, "SpeechRecognizer failed $consecutiveErrorRestarts times; stopping")
                        _error.value = "Speech recognition failed repeatedly (error $error)."
                        // Full teardown, not just the flags: the bail-out used to leave the audio
                        // chime muted and the EXTRA_AUDIO_SOURCE pipe open for the rest of the
                        // session, so every later start was silent.
                        stopInternal()
                        return
                    }
                    val delayMs = (100L shl (consecutiveErrorRestarts - 1).coerceAtMost(4)).coerceAtMost(2_000L)
                    Log.i(TAG, "Restarting SpeechRecognizer in ${delayMs}ms (error=$error, attempt=$consecutiveErrorRestarts)")
                    mainHandler.postDelayed({
                        if (isListening) {
                            try {
                                startListeningIntent()
                            } catch (e: Exception) {
                                Log.e(TAG, "Error restarting SpeechRecognizer", e)
                            }
                        }
                    }, delayMs)
                }
            }

            override fun onResults(results: Bundle?) {
                consecutiveErrorRestarts = 0
                handleSpeechResults(results, isFinal = true)
                if (isListening) {
                    mainHandler.postDelayed({
                        if (isListening) {
                            try {
                                startListeningIntent()
                            } catch (e: Exception) {
                                Log.e(TAG, "Error restarting SpeechRecognizer after results", e)
                            }
                        }
                    }, 100)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                consecutiveErrorRestarts = 0
                handleSpeechResults(partialResults, isFinal = false)
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        }
    }

    private fun handleSpeechResults(bundle: Bundle?, isFinal: Boolean) {
        val matches = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        if (isFinal) {
            Log.i(TAG, "onResults(isFinal=true) matches=$matches keys=${bundle?.keySet()}")
        }
        val text = matches?.firstOrNull()?.trim().orEmpty()
        if (text.isNotEmpty() && WhisperTranscriptFilter.isUseful(text)) {
            synchronized(transcriptLock) {
                val uncommitted = stripCommittedPrefix(text, committedPrefix)
                if (isFinal) {
                    val trimmed = WhisperTranscriptFilter.trimToMaxLength(
                        uncommitted,
                        MAX_PARTIAL_TRANSCRIPT_CHARS
                    )
                    committedPrefix = ""
                    _partialTranscript.value = ""
                    if (trimmed.isNotBlank()) {
                        onFinalPhrase?.invoke(trimmed)
                    }
                } else {
                    val prev = _partialTranscript.value.trim()
                    val next = WhisperTranscriptFilter.trimToMaxLength(
                        uncommitted,
                        MAX_PARTIAL_TRANSCRIPT_CHARS
                    ).trim()
                    if (shouldCommitPreviousPartial(prev, next)) {
                        onFinalPhrase?.invoke(prev)
                    }
                    _partialTranscript.value = next
                }
            }
        } else if (isFinal) {
            // In AMBIENT_CONTINUOUS/DICTATION_MODE, SODA sometimes delivers all text via onPartialResults
            // and sends an empty onResults bundle on 30s restart — flush the last partial as final!
            val fallbackFinal = synchronized(transcriptLock) {
                val p = _partialTranscript.value.trim()
                _partialTranscript.value = ""
                committedPrefix = ""
                p
            }
            if (fallbackFinal.isNotBlank()) {
                onFinalPhrase?.invoke(fallbackFinal)
            }
        }
    }

    private fun openFreshAudioPipe(): ParcelFileDescriptor? {
        closeAudioPipe()
        return try {
            val fds = ParcelFileDescriptor.createPipe()
            synchronized(pipeLock) {
                pipeReadFd = fds[0]
                pipeOut = ParcelFileDescriptor.AutoCloseOutputStream(fds[1])
            }
            fds[0]
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create EXTRA_AUDIO_SOURCE pipe", e)
            null
        }
    }

    private fun closeAudioPipe() {
        synchronized(pipeLock) {
            runCatching { pipeOut?.close() }
            pipeOut = null
            runCatching { pipeReadFd?.close() }
            pipeReadFd = null
        }
    }

    private fun startPipeWriter() {
        pipeWriterJob?.cancel()
        pcmQueue.clear()
        decimatePhase = 0
        decimateSum = 0
        pipeWriterJob = scope.launch(Dispatchers.IO) {
            while (isActive && isListening) {
                val chunk = try {
                    pcmQueue.poll(100, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                } ?: continue

                val out = synchronized(pipeLock) { pipeOut } ?: continue
                try {
                    out.write(chunk)
                } catch (_: Exception) {
                    // Broken pipe during SpeechRecognizer utterance restart
                }
            }
        }
    }

    override fun sendAudio(pcm: ByteArray) {
        if (!useExternalAudioPipe || !isListening || pcm.size < 2) return
        // Decimate 48kHz PCM16-LE -> 16kHz PCM16-LE using 3-tap boxcar average
        val outSamples = (pcm.size / 2 + decimatePhase) / 3
        if (outSamples <= 0) return
        val out = ByteArray(outSamples * 2)
        var outIdx = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            decimateSum += sample
            decimatePhase++
            if (decimatePhase == 3) {
                val avg = (decimateSum / 3).coerceIn(-32768, 32767)
                if (outIdx + 1 < out.size) {
                    out[outIdx] = (avg and 0xFF).toByte()
                    out[outIdx + 1] = ((avg shr 8) and 0xFF).toByte()
                    outIdx += 2
                }
                decimateSum = 0
                decimatePhase = 0
            }
            i += 2
        }
        if (outIdx > 0) {
            val payload = if (outIdx == out.size) out else out.copyOf(outIdx)
            if (!pcmQueue.offer(payload)) {
                pcmQueue.poll()
                pcmQueue.offer(payload)
            }
        }
    }

    override fun commitAudio() {}

    override fun updateLiveText(newText: String) {
        synchronized(transcriptLock) {
            val currentUncommitted = _partialTranscript.value.trim()
            val trimmedNew = newText.trim()

            if (currentUncommitted.isNotEmpty() && currentUncommitted != trimmedNew) {
                val committedChunk = if (trimmedNew.isEmpty()) {
                    currentUncommitted
                } else if (currentUncommitted.endsWith(trimmedNew, ignoreCase = true)) {
                    currentUncommitted.substring(0, currentUncommitted.length - trimmedNew.length).trim()
                } else {
                    currentUncommitted
                }

                if (committedChunk.isNotEmpty()) {
                    committedPrefix = if (committedPrefix.isEmpty()) {
                        committedChunk
                    } else {
                        "$committedPrefix $committedChunk"
                    }
                }
            }

            _partialTranscript.value = WhisperTranscriptFilter.trimToMaxLength(
                trimmedNew,
                MAX_PARTIAL_TRANSCRIPT_CHARS
            )
        }
    }

    override fun clearLive() {
        synchronized(transcriptLock) {
            committedPrefix = ""
            _partialTranscript.value = ""
        }
    }

    private fun restartListening() {
        mainHandler.post {
            if (isListening) {
                try {
                    initSpeechRecognizer()
                    startListeningIntent()
                } catch (e: Exception) {
                    Log.e(TAG, "Error restarting SpeechRecognizer on language change", e)
                }
            }
        }
    }

    private fun destroySpeechRecognizer() {
        speechRecognizer?.let { recognizer ->
            runCatching { recognizer.cancel() }
            runCatching { recognizer.destroy() }
        }
        speechRecognizer = null
    }

    private fun stopInternal() {
        isListening = false
        _isConnected.value = false
        pipeWriterJob?.cancel()
        pipeWriterJob = null
        pcmQueue.clear()
        closeAudioPipe()
        destroySpeechRecognizer()

        // Drop every queued callback (restarts, mute toggles, result restarts) so a pending
        // postDelayed cannot resurrect the recognizer or unmute the streams after teardown.
        mainHandler.removeCallbacksAndMessages(null)
        // Unmute immediately rather than on a delayed post that the removal above would cancel.
        muteSystemChimes(false)
    }

    override fun stop() {
        mainHandler.post {
            stopInternal()
        }
    }

    override fun release() {
        stop()
    }
}

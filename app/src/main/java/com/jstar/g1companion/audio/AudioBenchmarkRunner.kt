package com.jstar.g1companion.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import java.io.RandomAccessFile
import com.jstar.g1companion.BuildConfig
import com.jstar.g1companion.service.MicLoopbackController
import com.jstar.g1companion.service.toMicProfile
import com.jstar.g1companion.transcribe.CloudWhisperTranscriber
import com.jstar.g1companion.transcribe.NativeSpeechTranscriber
import com.jstar.g1companion.transcribe.TranscriberEngine
import com.jstar.g1companion.utils.AudioCapturePipeline
import com.jstar.speechdsp.AudioClassifierHelper
import com.jstar.speechdsp.CausalDereverbFilter
import com.jstar.speechdsp.NeuralAdaptiveAudioEngine
import com.jstar.speechdsp.SpeechGatedGainController
import com.jstar.speechdsp.VocalPresenceEqFilter
import com.jstar.speechdsp.YamnetScores
import com.jstar.speechdsp.MicProfile
import com.jstar.speechdsp.DspTargetProfile
import com.jstar.speechdsp.AudioEnvironmentMode
import com.jstar.speechdsp.MicCalibration
import com.jstar.speechdsp.DeepFilterNetHelper
import com.jstar.speechdsp.HighPassFilter
import com.jstar.speechdsp.RNNoiseHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class BenchmarkMode(val cliName: String, val label: String) {
    RAW("raw", "Raw"),
    AGC_ONLY("agc_only", "AGC + HPF"),
    RNNOISE("rnnoise", "RNNoise + AGC"),
    RULES("rules", "Rules (DF 0.33)"),
    ONNX("onnx", "Neural ONNX"),
    CLOUD_ONNX("cloud_onnx", "Cloud 2.1 + ONNX"),
    // The `zipformer_onnx` cliName is read by audio-lab/run_phone_benchmark.py and names historical
    // log files, so it stays. The label is display-only: this engine runs whichever 1:1 offline
    // bundle matches `language` (Thai Zipformer, English/Spanish Parakeet), not just Thai.
    ZIPFORMER_ONNX("zipformer_onnx", "Offline ONNX (Thai/English/Spanish)"),
    RECORD_MIC("record_mic", "Record Real Mic");

    companion object {
        fun fromCli(raw: String?): BenchmarkMode =
            entries.firstOrNull { it.cliName.equals(raw, ignoreCase = true) } ?: ONNX
    }
}

data class BenchmarkLaunchRequest(
    val wavName: String,
    val mode: BenchmarkMode,
    val language: String = "th",
    val durationSec: Int = 122,
    val micSource: String = "phone",
    val autoStart: Boolean = true,
    val requestId: Long = System.currentTimeMillis()
)

data class BenchmarkPhrase(
    val elapsedSec: Float,
    val text: String
)

data class AudioBenchmarkUiState(
    val isRunning: Boolean = false,
    val status: String = "Ready (Dev Mode)",
    val wavName: String = "trimmed_set1_train.wav",
    val mode: BenchmarkMode = BenchmarkMode.ONNX,
    val language: String = "th",
    val progress: Float = 0f,
    val elapsedSec: Float = 0f,
    val totalSec: Float = 0f,
    val sileroProb: Float = 0f,
    val dfStrength: Float = 0f,
    val highPassEnabled: Boolean = false,
    val targetDb: Float = -16f,
    val activeGain: Float = 1f,
    val gateOpen: Boolean = true,
    val sentPct: Float = 100f,
    val avgInferMs: Float = 0f,
    val partialText: String = "",
    val phrases: List<BenchmarkPhrase> = emptyList(),
    val lastResultPath: String? = null,
    val error: String? = null
)

/**
 * Developer-Mode on-device audio benchmark runner.
 * Feeds a local 16 kHz mono WAV through RAW / RULES / NEURAL ONNX into real Android
 * `NativeSpeechTranscriber` via `EXTRA_AUDIO_SOURCE` at 1x real-time pace, updating live UI
 * telemetry and writing a compact JSON report for `audio-lab/run_phone_benchmark.py`.
 */
object AudioBenchmarkRunner {
    private const val TAG = "AudioBenchmarkRunner"
    private const val FRAME_SAMPLES_16K = 1600 // 100 ms @ 16 kHz
    private const val FRAME_SAMPLES_48K = 4800 // 100 ms @ 48 kHz

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(AudioBenchmarkUiState())
    val state: StateFlow<AudioBenchmarkUiState> = _state.asStateFlow()

    private val _launchRequest = MutableStateFlow<BenchmarkLaunchRequest?>(null)
    val launchRequest: StateFlow<BenchmarkLaunchRequest?> = _launchRequest.asStateFlow()

    private var runJob: Job? = null

    @Volatile
    var glassesProvider: (() -> com.jstar.g1companion.core.G1?)? = null

    @Volatile
    var repositoryProvider: (() -> com.jstar.g1companion.repository.G1Repository?)? = null

    @Volatile
    var apiKeyProvider: (() -> String)? = null

    fun postLaunchRequest(request: BenchmarkLaunchRequest) {
        _launchRequest.value = request
    }

    fun consumeLaunchRequest() {
        _launchRequest.value = null
    }

    fun audioLabDir(context: Context): File {
        val dir = File(context.getExternalFilesDir(null), "audio_lab")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun stop() {
        runJob?.cancel()
        runJob = null
        _state.update { it.copy(isRunning = false, status = "Stopped") }
    }

    fun start(
        context: Context,
        wavName: String,
        mode: BenchmarkMode,
        language: String = "th",
        durationSec: Int = 122,
        micSource: String = "phone"
    ) {
        runJob?.cancel()
        val appContext = context.applicationContext
        if (mode == BenchmarkMode.RECORD_MIC) {
            _state.value = AudioBenchmarkUiState(
                isRunning = true,
                status = "Recording ${micSource.uppercase()} mic ($durationSec s) -> $wavName",
                wavName = wavName,
                mode = mode,
                totalSec = durationSec.toFloat()
            )
            runJob = scope.launch {
                val outFile = File(audioLabDir(appContext), wavName)
                if (micSource.equals("glasses", ignoreCase = true)) {
                    recordGlassesMicWav(outFile, durationSec)
                } else {
                    recordRealMicWav(appContext, outFile, durationSec, micSource)
                }
            }
            return
        }
        val wavFile = File(audioLabDir(appContext), wavName)
        if (!wavFile.exists()) {
            _state.update {
                it.copy(
                    isRunning = false,
                    wavName = wavName,
                    mode = mode,
                    status = "WAV not found",
                    error = "Missing ${wavFile.absolutePath}. Push via run_phone_benchmark.py."
                )
            }
            return
        }

        _state.value = AudioBenchmarkUiState(
            isRunning = true,
            status = "Loading ${wavFile.name} (${mode.label})...",
            wavName = wavName,
            mode = mode,
            language = language
        )

        runJob = scope.launch {
            executeBenchmark(appContext, wavFile, mode, language, micSource)
        }
    }

    private suspend fun executeBenchmark(
        context: Context,
        wavFile: File,
        mode: BenchmarkMode,
        language: String,
        micSource: String = "phone"
    ) {
        val pcm16k = try {
            readWav16kMonoShorts(wavFile)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read WAV", e)
            _state.update { it.copy(isRunning = false, status = "WAV read error", error = e.message) }
            return
        }

        val totalFrames = (pcm16k.size + FRAME_SAMPLES_16K - 1) / FRAME_SAMPLES_16K
        val totalSec = pcm16k.size / 16_000f

        val isCloud = mode == BenchmarkMode.CLOUD_ONNX
        val isZipformer = mode == BenchmarkMode.ZIPFORMER_ONNX
        val transcriber: TranscriberEngine = when {
            isCloud -> {
                // Encrypted store only (plaintext is migrated away at launch).
                val savedKey = com.jstar.g1companion.utils.SecureSecrets.getApiKey(context)
                    ?: com.jstar.g1companion.utils.SecureSecrets.migrateLegacyApiKey(
                        context = context,
                        legacyPrefsName = "g1_settings",
                        fallback = BuildConfig.OPENAI_API_KEY
                    )
                CloudWhisperTranscriber(scope, apiKey = savedKey).apply {
                    sourceLanguage = language
                    model = "gpt-realtime-2.1-mini"
                }
            }
            isZipformer -> {
                // The offline engine is spec-driven (Thai Zipformer vs English/Spanish Parakeet), so
                // the benchmark must pick the same 1:1 bundle the app would for this language.
                // Anything with no bundle keeps the historical Thai default.
                val spec = com.jstar.g1companion.download.ZipformerModelSpec.ALL
                    .firstOrNull { language.lowercase().startsWith(it.languageCode) }
                    ?: com.jstar.g1companion.download.ZipformerModelSpec.THAI
                com.jstar.g1companion.transcribe.SherpaZipformerThaiTranscriber(scope, context, spec).apply {
                    sourceLanguage = spec.languageCode
                }
            }
            else -> {
                NativeSpeechTranscriber(scope, context).apply {
                    sourceLanguage = language
                }
            }
        }
        val collectedPhrases = mutableListOf<BenchmarkPhrase>()
        val startWallMs = SystemClock.elapsedRealtime()

        transcriber.onFinalPhrase = { text ->
            val clean = text.trim()
            if (clean.isNotEmpty()) {
                val elapsed = (SystemClock.elapsedRealtime() - startWallMs) / 1000f
                val phrase = BenchmarkPhrase(elapsedSec = elapsed, text = clean)
                synchronized(collectedPhrases) { collectedPhrases.add(phrase) }
                _state.update { it.copy(phrases = it.phrases + phrase) }
                Log.i(TAG, "[${mode.cliName} @ ${"%.1f".format(elapsed)}s] FINAL: $clean")
            }
        }

        val partialJob = scope.launch {
            transcriber.partialTranscript.collect { partial ->
                _state.update { it.copy(partialText = partial) }
            }
        }
        val errorJob = scope.launch {
            transcriber.error.collect { err ->
                if (!err.isNullOrBlank()) {
                    Log.w(TAG, "NativeSpeechTranscriber error: $err")
                }
            }
        }

        val highPassFilter = HighPassFilter().apply { reset() }
        val dereverbFilter = CausalDereverbFilter().apply { reset() }
        val vocalEqFilter = VocalPresenceEqFilter().apply { reset() }
        val rnNoiseHelper = if (mode == BenchmarkMode.RNNOISE) RNNoiseHelper().apply { reset() } else null
        val deepFilter = if (mode == BenchmarkMode.RULES || mode == BenchmarkMode.ONNX || mode == BenchmarkMode.CLOUD_ONNX || mode == BenchmarkMode.ZIPFORMER_ONNX) DeepFilterNetHelper(context) else null
        val audioSourceEnum = when {
            micSource.equals("glasses", ignoreCase = true) -> MicLoopbackController.AudioSource.GLASSES
            micSource.equals("bluetooth", ignoreCase = true) -> MicLoopbackController.AudioSource.BLUETOOTH
            else -> MicLoopbackController.AudioSource.PHONE
        }
        val agc = SpeechGatedGainController().apply { reset(audioSourceEnum.toMicProfile()) }
        val neuralEngine = if (mode == BenchmarkMode.ONNX || mode == BenchmarkMode.CLOUD_ONNX || mode == BenchmarkMode.ZIPFORMER_ONNX) {
            NeuralAdaptiveAudioEngine(context).apply { reset(audioSourceEnum.toMicProfile()) }
        } else null
        val yamnetHelper = if (mode == BenchmarkMode.ONNX || mode == BenchmarkMode.CLOUD_ONNX || mode == BenchmarkMode.ZIPFORMER_ONNX) AudioClassifierHelper(context) else null
        val yamnetRing = FloatArray(16_000)
        var yamnetRingPos = 0
        var latestYamnet = YamnetScores()

        val noiseFloorForAgc = if (audioSourceEnum == MicLoopbackController.AudioSource.GLASSES) -65f else -55f
        var inferMsSum = 0.0
        var inferCount = 0

        try {
            transcriber.start()
            if (isZipformer) {
                val initDeadline = SystemClock.elapsedRealtime() + 12_000L
                while (!transcriber.isConnected.value && SystemClock.elapsedRealtime() < initDeadline) {
                    delay(100)
                }
            } else {
                delay(if (isCloud) 1500 else 450)
            }

            _state.update {
                it.copy(
                    status = "Streaming ${mode.label} -> Native Android ($language)",
                    totalSec = totalSec
                )
            }

            val streamStartMs = SystemClock.elapsedRealtime()
            val frame16k = ShortArray(FRAME_SAMPLES_16K)

            for (frameIdx in 0 until totalFrames) {
                if (!scope.isActive || runJob?.isActive != true) break

                val srcStart = frameIdx * FRAME_SAMPLES_16K
                val copyLen = (pcm16k.size - srcStart).coerceAtMost(FRAME_SAMPLES_16K)
                frame16k.fill(0)
                if (copyLen > 0) {
                    System.arraycopy(pcm16k, srcStart, frame16k, 0, copyLen)
                }

                val raw48k = upsample16kTo48kPcm16(frame16k)
                var dfStr = 0f
                var hpOn = false
                var tgtDb = -16f
                var gain = 1f
                var sileroProb = 1f
                var gateOpen = true
                var sentPct = 100f

                when (mode) {
                    BenchmarkMode.RAW -> {
                        transcriber.sendAudio(raw48k)
                    }
                    BenchmarkMode.AGC_ONLY -> {
                        hpOn = true
                        val hpf = highPassFilter.process(raw48k)
                        val rawDb = SpeechGatedGainController.computeRmsDb(raw48k)
                        val postDb = SpeechGatedGainController.computeRmsDb(hpf)
                        gain = agc.updateGain(rawDb, postDb, -55f, 0.8f, 0.1f, -16f)
                        val outPcm = agc.applyGainAndSoftLimit(hpf, gain)
                        transcriber.sendAudio(outPcm)
                    }
                    BenchmarkMode.RNNOISE -> {
                        hpOn = true
                        val hpf = highPassFilter.process(raw48k)
                        val rnOut = rnNoiseHelper?.process(hpf) ?: hpf
                        val rawDb = SpeechGatedGainController.computeRmsDb(raw48k)
                        val postDb = SpeechGatedGainController.computeRmsDb(rnOut)
                        gain = agc.updateGain(rawDb, postDb, -55f, 0.8f, 0.1f, -16f)
                        val outPcm = agc.applyGainAndSoftLimit(rnOut, gain)
                        transcriber.sendAudio(outPcm)
                    }
                    BenchmarkMode.RULES -> {
                        hpOn = true
                        dfStr = 0.33f
                        val hpf = highPassFilter.process(raw48k)
                        val dfOut = deepFilter?.process(hpf, dfStr) ?: hpf
                        val rawDb = SpeechGatedGainController.computeRmsDb(raw48k)
                        val postDb = SpeechGatedGainController.computeRmsDb(dfOut)
                        gain = agc.updateGain(rawDb, postDb, -55f, 0.8f, 0.1f, -16f)
                        val outPcm = agc.applyGainAndSoftLimit(dfOut, gain)
                        transcriber.sendAudio(outPcm)
                    }
                    BenchmarkMode.ONNX, BenchmarkMode.CLOUD_ONNX, BenchmarkMode.ZIPFORMER_ONNX -> {
                        val engine = neuralEngine!!
                        // Feed 1.0s rolling window into YAMNet every 10 frames (1.0s) matching RawAudioSideTap
                        if (yamnetHelper != null) {
                            for (i in 0 until FRAME_SAMPLES_16K) {
                                yamnetRing[yamnetRingPos] = frame16k[i] / 32768f
                                yamnetRingPos = (yamnetRingPos + 1) % yamnetRing.size
                            }
                            if (frameIdx >= 9 && frameIdx % 10 == 9) {
                                val ordered = FloatArray(yamnetRing.size)
                                val tail = yamnetRing.size - yamnetRingPos
                                System.arraycopy(yamnetRing, yamnetRingPos, ordered, 0, tail)
                                System.arraycopy(yamnetRing, 0, ordered, tail, yamnetRingPos)
                                latestYamnet = YamnetScores.fromLabels(yamnetHelper.classify(ordered))
                            }
                        }
                        val decision = engine.evaluateFrame(
                            rawPcm48k = raw48k,
                            maxDeepFilterStrength = 0.42f,
                            yamnet = latestYamnet
                        )
                        inferMsSum += decision.inferMs
                        inferCount++
                        sileroProb = decision.sileroSpeechProb
                        hpOn = decision.profile.highPassEnabled
                        dfStr = if (decision.profile.deepFilterEnabled) decision.profile.deepFilterStrength else 0f
                        tgtDb = decision.targetSpeechDb

                        val hpf = if (hpOn) highPassFilter.process(raw48k) else raw48k
                        val dryOut = if (decision.dereverbStrength > 0.01f) {
                            dereverbFilter.process(hpf, strength = decision.dereverbStrength)
                        } else hpf
                        val eqOut = if (decision.vocalEqMix > 0.01f) vocalEqFilter.process(dryOut, decision.vocalEqMix) else dryOut
                        val dfOut = if (dfStr >= 0.05f) deepFilter?.process(eqOut, dfStr) ?: eqOut else eqOut
                        val rawDb = SpeechGatedGainController.computeRmsDb(raw48k)
                        val postDb = SpeechGatedGainController.computeRmsDb(dfOut)
                        gain = agc.updateGain(
                            rawRmsDb = rawDb,
                            postFilterRmsDb = postDb,
                            noiseFloorDb = noiseFloorForAgc,
                            speechProb = sileroProb,
                            dtSeconds = 0.1f,
                            targetSpeechDbOverride = tgtDb,
                            requireSpeechProbGate = false,
                            maxRiseDbPerSecOverride = 15.0f
                        )
                        val outPcm = agc.applyGainAndSoftLimit(dfOut, gain)
                        engine.recordPostFilterFeedback(postDb, agc.lastLimiterActive)

                        if (isCloud) {
                            // Cloud Whisper / gpt-realtime-2.1-mini: skip dead-air WebSocket frames via Silero Pre-Roll Gate!
                            val chunks = engine.speechGate.process(
                                pcmFrame = outPcm,
                                speechProb = sileroProb,
                                emitSilenceWhenClosed = false
                            )
                            for (c in chunks) {
                                transcriber.sendAudio(c)
                            }
                            gateOpen = engine.speechGate.isOpen
                            sentPct = engine.speechGate.sentRatio * 100f
                        } else {
                            // Stream continuously to Google SODA (no hard-zero gate resets)
                            transcriber.sendAudio(outPcm)
                            gateOpen = sileroProb >= 0.35f
                            sentPct = 100f
                        }
                    }
                    BenchmarkMode.RECORD_MIC -> Unit
                }

                if (frameIdx % 2 == 0 || frameIdx == totalFrames - 1) {
                    val avgMs = if (inferCount > 0) (inferMsSum / inferCount).toFloat() else 0f
                    _state.update {
                        it.copy(
                            progress = (frameIdx + 1).toFloat() / totalFrames.coerceAtLeast(1),
                            elapsedSec = (frameIdx + 1) * 0.1f,
                            sileroProb = sileroProb,
                            dfStrength = dfStr,
                            highPassEnabled = hpOn,
                            targetDb = tgtDb,
                            activeGain = gain,
                            gateOpen = gateOpen,
                            sentPct = sentPct,
                            avgInferMs = avgMs
                        )
                    }
                }

                val targetElapsedMs = (frameIdx + 1) * 100L
                val sleepMs = targetElapsedMs - (SystemClock.elapsedRealtime() - streamStartMs)
                if (sleepMs > 0) delay(sleepMs)
            }

            // Send up to 6.0s trailing silence so SpeechRecognizer finalizes the last Thai phrase cleanly
            _state.update { it.copy(status = "Finalizing last phrase...") }
            val silentFrame = ByteArray(FRAME_SAMPLES_48K * 2)
            for (i in 0 until 60) {
                if (runJob?.isActive != true) break
                transcriber.sendAudio(silentFrame)
                delay(100)
            }
            transcriber.commitAudio()
            delay(500)

            // If SODA still has an uncommitted trailing partial (e.g. 30s window didn't wrap yet), include it
            val trailingPartial = transcriber.partialTranscript.value.trim()
            val finalPhrases = synchronized(collectedPhrases) {
                val list = collectedPhrases.toMutableList()
                if (!isZipformer && trailingPartial.isNotEmpty() && list.none { it.text == trailingPartial }) {
                    val elapsed = (SystemClock.elapsedRealtime() - startWallMs) / 1000f
                    list.add(BenchmarkPhrase(elapsedSec = elapsed, text = trailingPartial))
                }
                list.toList()
            }
            val fullTranscript = finalPhrases.joinToString(" ") { it.text }.trim()
            val avgMs = if (inferCount > 0) (inferMsSum / inferCount).toFloat() else 0f
            val finalSentPct = neuralEngine?.speechGate?.sentRatio?.times(100f) ?: 100f

            val outFile = File(audioLabDir(context), "result_${mode.cliName}.json")
            val json = JSONObject().apply {
                put("mode", mode.cliName)
                put("wavName", wavFile.name)
                put("language", language)
                put("durationSec", totalSec)
                put("sentPct", finalSentPct)
                put("avgInferMs", avgMs)
                put("useExternalAudioPipe", (transcriber as? NativeSpeechTranscriber)?.useExternalAudioPipe ?: false)
                put("fullTranscript", fullTranscript)
                put("phrases", JSONArray().apply {
                    for (p in finalPhrases) {
                        put(JSONObject().apply {
                            put("elapsedSec", p.elapsedSec)
                            put("text", p.text)
                        })
                    }
                })
                put("completedAtMs", System.currentTimeMillis())
            }
            outFile.writeText(json.toString(2))
            Log.i(TAG, "Benchmark complete [${mode.cliName}]: ${finalPhrases.size} phrases -> ${outFile.absolutePath}")

            _state.update {
                it.copy(
                    isRunning = false,
                    progress = 1f,
                    status = "Done (${finalPhrases.size} phrases, sent ${"%.1f".format(finalSentPct)}%)",
                    sentPct = finalSentPct,
                    avgInferMs = avgMs,
                    lastResultPath = outFile.absolutePath
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Benchmark failed", e)
            _state.update { it.copy(isRunning = false, status = "Error", error = e.message) }
        } finally {
            partialJob.cancel()
            errorJob.cancel()
            runCatching { transcriber.stop() }
            runCatching { rnNoiseHelper?.release() }
            runCatching { deepFilter?.release() }
            runCatching { neuralEngine?.release() }
            runCatching { yamnetHelper?.release() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun recordRealMicWav(context: Context, outFile: File, durationSec: Int, micSource: String = "phone") {
        val sr = 16_000
        val useBt = micSource.equals("bluetooth", ignoreCase = true)
        val pipeline = if (useBt) AudioCapturePipeline(context) else null
        val btDevice = if (useBt) pipeline?.startBluetoothMic() else null
        if (useBt && btDevice == null) {
            _state.update {
                it.copy(
                    isRunning = false,
                    status = "No Bluetooth earbud mic found",
                    error = "Connect your Bluetooth earbuds to Pixel 7 first, then retry."
                )
            }
            return
        }
        val sourceLabel = if (useBt) "BT (${btDevice?.productName ?: "Earbuds"})" else "Phone Mic"
        val audioSource = if (useBt) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.MIC
        val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val bufSize = (minBuf * 2).coerceAtLeast(3200)
        val record = AudioRecord(
            audioSource,
            sr,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufSize
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            _state.update { it.copy(isRunning = false, status = "Mic init failed", error = "AudioRecord not initialized") }
            record.release()
            pipeline?.stopBluetoothMic()
            return
        }
        if (btDevice != null) {
            val routed = record.setPreferredDevice(btDevice)
            Log.i(TAG, "recordRealMicWav setPreferredDevice(${btDevice.productName}) -> $routed")
        }
        val targetBytes = sr.toLong() * 2L * durationSec.toLong()
        var written = 0L
        val chunk = ByteArray(3200) // 100 ms @ 16 kHz PCM16
        val raf = RandomAccessFile(outFile, "rw")
        try {
            raf.setLength(0)
            raf.write(ByteArray(44))
            record.startRecording()
            while (written < targetBytes && runJob?.isActive == true) {
                val n = record.read(chunk, 0, chunk.size, AudioRecord.READ_BLOCKING)
                if (n > 0) {
                    val valid = n - (n % 2)
                    raf.write(chunk, 0, valid)
                    written += valid
                    val rms = SpeechGatedGainController.computeRmsDb(if (valid == chunk.size) chunk else chunk.copyOf(valid))
                    val sec = written / (sr * 2f)
                    _state.update {
                        it.copy(
                            progress = (written.toFloat() / targetBytes.toFloat()).coerceIn(0f, 1f),
                            elapsedSec = sec,
                            targetDb = rms,
                            status = "Recording $sourceLabel (${"%.1f".format(sec)}s / ${durationSec}s | ${"%.1f".format(rms)} dBFS)"
                        )
                    }
                }
            }
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt((written + 36).toInt())
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16)
                putShort(1)
                putShort(1)
                putInt(sr)
                putInt(sr * 2)
                putShort(2)
                putShort(16)
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(written.toInt())
            }
            raf.seek(0)
            raf.write(header.array())
            _state.update {
                it.copy(
                    isRunning = false,
                    progress = 1f,
                    status = "Saved Real Mic WAV: ${outFile.name} (${written / 1024} KB)",
                    lastResultPath = outFile.absolutePath
                )
            }
            Log.i(TAG, "Saved real mic WAV: ${outFile.absolutePath} ($written bytes)")
        } catch (e: Exception) {
            Log.e(TAG, "Real mic recording error", e)
            _state.update { it.copy(isRunning = false, status = "Mic record error", error = e.message) }
        } finally {
            runCatching { record.stop() }
            runCatching { record.release() }
            runCatching { pipeline?.stopBluetoothMic() }
            runCatching { raf.close() }
        }
    }

    private suspend fun recordGlassesMicWav(outFile: File, durationSec: Int) {
        val g1 = glassesProvider?.invoke()
        if (g1 == null) {
            _state.update {
                it.copy(
                    isRunning = false,
                    status = "Even G1 Glasses not connected",
                    error = "Connect your Even Realities G1 glasses in the app first, then retry."
                )
            }
            return
        }
        val sr = 16_000
        val repo = repositoryProvider?.invoke()
        val targetBytes = sr.toLong() * 2L * durationSec.toLong()
        var written = 0L
        var decoderState = 0L
        val raf = RandomAccessFile(outFile, "rw")
        try {
            raf.setLength(0)
            raf.write(ByteArray(44))
            decoderState = com.jstar.g1companion.cpp.Cpp.createLC3Decoder(sr)
            g1.setMicrophoneHeadLift(true)
            repo?.displayManager?.startNativeTranscribeMode()
            g1.setMicEnabled(true)
            val startWallMs = SystemClock.elapsedRealtime()
            val maxWallMs = (durationSec + 4) * 1000L

            kotlinx.coroutines.withTimeoutOrNull(maxWallMs) {
                g1.micData.collect { encodedData ->
                    if (written >= targetBytes || runJob?.isActive != true || (SystemClock.elapsedRealtime() - startWallMs) >= maxWallMs) {
                        throw kotlinx.coroutines.CancellationException("Glasses recording target reached")
                    }
                    val pcm = com.jstar.g1companion.cpp.Cpp.decodeLC3(decoderState, encodedData, sr)
                    if (pcm != null && pcm.isNotEmpty()) {
                        val valid = pcm.size - (pcm.size % 2)
                        if (valid > 0) {
                            raf.write(pcm, 0, valid)
                            written += valid
                            val rms = SpeechGatedGainController.computeRmsDb(if (valid == pcm.size) pcm else pcm.copyOf(valid))
                            val sec = written / (sr * 2f)
                            _state.update {
                                it.copy(
                                    progress = (written.toFloat() / targetBytes.toFloat()).coerceIn(0f, 1f),
                                    elapsedSec = sec,
                                    targetDb = rms,
                                    status = "Recording G1 Glasses (${"%.1f".format(sec)}s / ${durationSec}s | ${"%.1f".format(rms)} dBFS)"
                                )
                            }
                        }
                    }
                }
            }
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Normal completion
        } catch (e: Exception) {
            Log.e(TAG, "G1 Glasses mic recording error", e)
            _state.update { it.copy(isRunning = false, status = "G1 mic error", error = e.message) }
        } finally {
            runCatching { g1.setMicEnabled(false) }
            runCatching { g1.setMicrophoneHeadLift(false) }
            runCatching { repo?.displayManager?.stopNativeMode() }
            if (decoderState != 0L) {
                runCatching { com.jstar.g1companion.cpp.Cpp.destroyLC3Decoder(decoderState) }
            }
            if (written > 0L) {
                val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put("RIFF".toByteArray(Charsets.US_ASCII))
                    putInt((written + 36).toInt())
                    put("WAVE".toByteArray(Charsets.US_ASCII))
                    put("fmt ".toByteArray(Charsets.US_ASCII))
                    putInt(16)
                    putShort(1)
                    putShort(1)
                    putInt(sr)
                    putInt(sr * 2)
                    putShort(2)
                    putShort(16)
                    put("data".toByteArray(Charsets.US_ASCII))
                    putInt(written.toInt())
                }
                runCatching {
                    raf.seek(0)
                    raf.write(header.array())
                }
                _state.update {
                    it.copy(
                        isRunning = false,
                        progress = 1f,
                        status = "Saved G1 Glasses WAV: ${outFile.name} (${written / 1024} KB)",
                        lastResultPath = outFile.absolutePath
                    )
                }
                Log.i(TAG, "Saved G1 glasses WAV: ${outFile.absolutePath} ($written bytes)")
            }
            runCatching { raf.close() }
        }
    }

    private fun readWav16kMonoShorts(file: File): ShortArray {
        val bytes = file.readBytes()
        require(bytes.size >= 44) { "Invalid WAV file (too small)" }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var dataStart = -1
        var dataSize = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = bb.getInt(pos + 4)
            if (id == "data") {
                dataStart = pos + 8
                dataSize = size.coerceAtMost(bytes.size - dataStart)
                break
            }
            pos += 8 + size + (size and 1)
        }
        require(dataStart >= 0 && dataSize > 0) { "WAV data chunk not found" }
        val sampleCount = dataSize / 2
        val out = ShortArray(sampleCount)
        bb.position(dataStart)
        bb.asShortBuffer().get(out)
        return out
    }

    /** 3x linear upsampling from 16 kHz mono shorts to 48 kHz 16-bit LE PCM bytes. */
    private fun upsample16kTo48kPcm16(in16k: ShortArray): ByteArray {
        val out = ByteArray(in16k.size * 3 * 2)
        var o = 0
        val lastIdx = in16k.size - 1
        for (i in in16k.indices) {
            val s0 = in16k[i].toInt()
            val s1 = if (i < lastIdx) in16k[i + 1].toInt() else s0
            val a = s0
            val b = (2 * s0 + s1) / 3
            val c = (s0 + 2 * s1) / 3
            out[o++] = (a and 0xFF).toByte()
            out[o++] = ((a shr 8) and 0xFF).toByte()
            out[o++] = (b and 0xFF).toByte()
            out[o++] = ((b shr 8) and 0xFF).toByte()
            out[o++] = (c and 0xFF).toByte()
            out[o++] = ((c shr 8) and 0xFF).toByte()
        }
        return out
    }

    /**
     * Drives the app's real [com.jstar.g1companion.translator.TranslationEngine] using the user's
     * saved API key in Settings over a JSON batch of captured scenes/phrases.
     */
    fun runTranslateBatch(
        context: Context,
        inputFileName: String,
        model: String = "gpt-4o-mini"
    ) {
        val appCtx = context.applicationContext
        runJob?.cancel()
        runJob = scope.launch {
            val outFile = File(audioLabDir(appCtx), "e2e_translate_result.json")
            try {
                val apiKey = apiKeyProvider?.invoke()?.trim().orEmpty()
                if (apiKey.isBlank()) {
                    throw IllegalStateException("OpenAI API key is blank in app Settings")
                }
                val inFile = File(audioLabDir(appCtx), inputFileName)
                require(inFile.exists()) { "Translate input not found: ${inFile.absolutePath}" }
                val rootIn = JSONObject(inFile.readText(Charsets.UTF_8))
                val scenesIn = rootIn.getJSONArray("scenes")

                val engine = com.jstar.g1companion.translator.TranslationEngine(
                    apiKey = apiKey,
                    scope = scope,
                    context = appCtx
                ).apply { this.model = model }

                val scenesOut = JSONArray()
                for (sIdx in 0 until scenesIn.length()) {
                    val sceneObj = scenesIn.getJSONObject(sIdx)
                    val sceneId = sceneObj.getString("id")
                    val srcLang = sceneObj.optString("sourceLang", "th")
                    val tgtLang = sceneObj.optString("targetLang", "en")
                    val phrasesIn = sceneObj.getJSONArray("phrases")

                    engine.clear()
                    val latenciesMs = mutableListOf<Long>()
                    val rawInitial = mutableListOf<String>()

                    for (pIdx in 0 until phrasesIn.length()) {
                        val pObj = phrasesIn.getJSONObject(pIdx)
                        val text = pObj.getString("text").trim()
                        if (text.isEmpty()) continue
                        val beforeCount = engine.translatedPhrases.value.size
                        val t0 = System.currentTimeMillis()
                        engine.queueTranslation(text, srcLang, tgtLang)
                        // Wait for this phrase to commit (or timeout after 25s)
                        val deadline = t0 + 25_000L
                        while (System.currentTimeMillis() < deadline) {
                            val list = engine.translatedPhrases.value
                            if (list.size > beforeCount && list[beforeCount].translatedText != "Translating...") {
                                break
                            }
                            delay(50L)
                        }
                        val elapsedMs = System.currentTimeMillis() - t0
                        latenciesMs.add(elapsedMs)
                        val latest = engine.translatedPhrases.value.getOrNull(beforeCount)
                        rawInitial.add(latest?.translatedText ?: "(timeout)")
                    }

                    // Capture final list (including any retroactive corrections from subsequent turns)
                    val finalList = engine.translatedPhrases.value
                    val phrasesOut = JSONArray()
                    for (i in finalList.indices) {
                        val item = finalList[i]
                        val origObj = phrasesIn.optJSONObject(i)
                        val initial = rawInitial.getOrNull(i) ?: item.translatedText
                        phrasesOut.put(JSONObject().apply {
                            put("elapsedSec", origObj?.optDouble("elapsedSec", 0.0) ?: 0.0)
                            put("originalText", item.originalText)
                            put("initialTranslation", initial)
                            put("finalTranslation", item.translatedText)
                            put("wasCorrected", initial != item.translatedText)
                            put("confidence", item.confidence)
                            put("latencyMs", latenciesMs.getOrNull(i) ?: 0L)
                        })
                    }

                    scenesOut.put(JSONObject().apply {
                        put("id", sceneId)
                        put("phraseCount", finalList.size)
                        put("avgLatencyMs", if (latenciesMs.isNotEmpty()) latenciesMs.average() else 0.0)
                        put("apiError", engine.apiError.value ?: JSONObject.NULL)
                        put("phrases", phrasesOut)
                    })
                    Log.i(TAG, "E2E_TRANSLATE scene=$sceneId phrases=${finalList.size} avgMs=${if (latenciesMs.isNotEmpty()) latenciesMs.average().toInt() else 0}")
                }

                val report = JSONObject().apply {
                    put("model", model)
                    put("completedAtMs", System.currentTimeMillis())
                    put("scenes", scenesOut)
                }
                outFile.writeText(report.toString(2), Charsets.UTF_8)
                Log.i(TAG, "E2E_TRANSLATE_DONE path=${outFile.absolutePath}")
            } catch (e: Exception) {
                Log.e(TAG, "E2E_TRANSLATE_ERROR: ${e.message}", e)
                val errObj = JSONObject().apply {
                    put("error", e.message ?: "unknown")
                    put("completedAtMs", System.currentTimeMillis())
                }
                runCatching { outFile.writeText(errObj.toString(2), Charsets.UTF_8) }
            }
        }
    }

    /**
     * Drives the **local NLLB** engine ([com.jstar.g1companion.translator.Translator]) over the same
     * JSON batch shape as [runTranslateBatch], so offline translation can be measured headlessly.
     *
     * Without this the only way to A/B anything in the local path (tokenizer prefix, decoder seeding,
     * cache mode) was driving the Text Translate screen by hand, which is why the SentencePiece prefix
     * gap (BACKLOG B-1) stayed unverified for so long.
     *
     * Writes `e2e_local_translate_result.json` next to the input.
     */
    fun runLocalTranslateBatch(
        context: Context,
        inputFileName: String,
        inputCode: String = "th",
        outputCode: String = "en"
    ) {
        val appCtx = context.applicationContext
        runJob?.cancel()
        runJob = scope.launch {
            val outFile = File(audioLabDir(appCtx), "e2e_local_translate_result.json")
            val translatorHolder = java.util.concurrent.atomic.AtomicReference<
                com.jstar.g1companion.translator.Translator?>(null)
            try {
                val inFile = File(audioLabDir(appCtx), inputFileName)
                require(inFile.exists()) { "Local translate input not found: ${inFile.absolutePath}" }
                val scenesIn = JSONObject(inFile.readText(Charsets.UTF_8)).getJSONArray("scenes")

                // Initialisation loads ~1 GB of ONNX sessions; block until the callback fires.
                val initLatch = CompletableDeferred<Boolean>()
                val translator = com.jstar.g1companion.translator.Translator(
                    context = appCtx,
                    mode = com.jstar.g1companion.translator.Translator.NLLB_CACHE,
                    initListener = object : com.jstar.g1companion.translator.Translator.InitListener {
                        override fun onInitializationFinished() {
                            initLatch.complete(true)
                        }

                        override fun onError(reasons: IntArray, value: Long) {
                            initLatch.complete(false)
                        }
                    }
                )
                translatorHolder.set(translator)
                val ready = withTimeoutOrNull(180_000L) { initLatch.await() } == true
                if (!ready) throw IllegalStateException("Local NLLB initialisation failed or timed out")

                val src = com.jstar.g1companion.translator.CustomLocale(inputCode)
                val tgt = com.jstar.g1companion.translator.CustomLocale(outputCode)

                val scenesOut = JSONArray()
                for (sIdx in 0 until scenesIn.length()) {
                    val sceneObj = scenesIn.getJSONObject(sIdx)
                    val sceneId = sceneObj.getString("id")
                    val phrasesIn = sceneObj.getJSONArray("phrases")
                    val phrasesOut = JSONArray()

                    for (pIdx in 0 until phrasesIn.length()) {
                        val text = phrasesIn.getJSONObject(pIdx).getString("text").trim()
                        if (text.isEmpty()) continue
                        val done = CompletableDeferred<Pair<String, Long>>()
                        val startedAt = System.currentTimeMillis()
                        translator.translate(
                            text,
                            src,
                            tgt,
                            object : com.jstar.g1companion.translator.Translator.TranslateListener {
                                override fun onTranslatedText(
                                    textToTranslate: String,
                                    translatedText: String,
                                    isFinal: Boolean
                                ) {
                                    if (isFinal) {
                                        done.complete(translatedText to (System.currentTimeMillis() - startedAt))
                                    }
                                }

                                override fun onFailure(reasons: IntArray, value: Long) {
                                    done.complete("(failure ${reasons.joinToString(",")})" to
                                        (System.currentTimeMillis() - startedAt))
                                }
                            }
                        )
                        val (translated, latencyMs) = withTimeoutOrNull(120_000L) { done.await() }
                            ?: ("(timeout)" to (System.currentTimeMillis() - startedAt))
                        phrasesOut.put(JSONObject().apply {
                            put("source", text)
                            put("translated", translated)
                            put("latencyMs", latencyMs)
                        })
                        Log.i(TAG, "LOCAL_TRANSLATE '$text' -> '$translated' (${latencyMs}ms)")
                    }

                    scenesOut.put(JSONObject().apply {
                        put("id", sceneId)
                        put("phrases", phrasesOut)
                    })
                }

                val report = JSONObject().apply {
                    put("engine", "nllb-local")
                    put("mode", com.jstar.g1companion.translator.Translator.NLLB_CACHE)
                    put("sourceLang", inputCode)
                    put("targetLang", outputCode)
                    put("completedAtMs", System.currentTimeMillis())
                    put("scenes", scenesOut)
                }
                outFile.writeText(report.toString(2), Charsets.UTF_8)
                Log.i(TAG, "LOCAL_TRANSLATE_DONE path=${outFile.absolutePath}")
            } catch (e: Exception) {
                Log.e(TAG, "LOCAL_TRANSLATE_ERROR: ${e.message}", e)
                val errObj = JSONObject().apply {
                    put("error", e.message ?: "unknown")
                    put("completedAtMs", System.currentTimeMillis())
                }
                runCatching { outFile.writeText(errObj.toString(2), Charsets.UTF_8) }
            } finally {
                // Frees the four sessions (~1 GB) whether the run succeeded or not.
                runCatching { translatorHolder.get()?.close() }
            }
        }
    }
}

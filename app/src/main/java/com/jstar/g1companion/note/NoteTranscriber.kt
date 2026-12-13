package com.jstar.g1companion.note

import android.content.Context
import com.jstar.g1companion.BuildConfig
import com.jstar.g1companion.download.ZipformerModelSpec
import com.jstar.g1companion.transcribe.NativeSpeechTranscriber
import com.jstar.g1companion.transcribe.SherpaZipformerThaiTranscriber
import com.jstar.g1companion.transcribe.TranscriberEngine
import com.jstar.g1companion.utils.G1HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Reads the PCM payload of a 16-bit mono WAV, skipping RIFF chunks. Returns null if unsupported.
 */
object WavPcm {
    /** Linear resampling to 48 kHz PCM16-LE (the recogniser's expected input). */
    fun resampleTo48k(pcm: ByteArray, sourceRate: Int): ByteArray {
        if (sourceRate == 48_000) return pcm
        if (sourceRate <= 0) return pcm
        val inSamples = pcm.size / 2
        if (inSamples == 0) return pcm
        val ratio = 48_000.0 / sourceRate
        val desired = (inSamples * ratio)
        // A long 8 kHz note upscaled 6x could size the output past Int.MAX_VALUE bytes and throw /
        // overflow; clamp instead of crashing.
        val maxSamples = (Int.MAX_VALUE / 2) - 1
        val outSamples = desired.toLong().coerceIn(1L, maxSamples.toLong()).toInt()
        val out = ByteArray(outSamples * 2)
        val src = java.nio.ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val dst = java.nio.ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        for (i in 0 until outSamples) {
            val pos = i / ratio
            val i0 = pos.toInt().coerceIn(0, inSamples - 1)
            val i1 = (i0 + 1).coerceAtMost(inSamples - 1)
            val frac = pos - i0
            val sample = (src.get(i0) * (1 - frac) + src.get(i1) * frac).toInt()
            dst.put(i, sample.coerceIn(-32768, 32767).toShort())
        }
        return out
    }

    /**
     * Duration in milliseconds, read from the RIFF chunk headers only.
     *
     * The note list used to call [readPcm16Mono] per row, which does `file.readBytes()` plus a
     * `copyOfRange` for the PCM payload â€” two full copies of every recording just to render a
     * "00:42" label. This walks the headers with a [RandomAccessFile] and skips every chunk body, so
     * its cost is independent of the file size.
     *
     * Returns 0 for anything that is not a 16-bit PCM WAV.
     */
    fun readDurationMs(file: File): Int {
        if (!file.exists()) return 0
        return try {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val fileLength = raf.length()
                if (fileLength < 44L) return 0
                val header = ByteArray(12)
                if (raf.read(header) != 12) return 0
                if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF") return 0
                if (String(header, 8, 4, Charsets.US_ASCII) != "WAVE") return 0

                var sampleRate = 0
                var channels = 0
                var bits = 0
                var dataBytes = -1L
                var offset = 12L
                val chunkHeader = ByteArray(8)
                while (offset + 8 <= fileLength) {
                    raf.seek(offset)
                    if (raf.read(chunkHeader) != 8) break
                    val id = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                    // Unsigned 32-bit chunk size; a negative Int would walk the offset backwards.
                    val size = ByteBuffer.wrap(chunkHeader, 4, 4)
                        .order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                    val body = offset + 8
                    when (id) {
                        "fmt " -> {
                            val fmt = ByteArray(16)
                            if (raf.read(fmt) == 16) {
                                channels = ByteBuffer.wrap(fmt, 2, 2)
                                    .order(ByteOrder.LITTLE_ENDIAN).short.toInt()
                                sampleRate = ByteBuffer.wrap(fmt, 4, 4)
                                    .order(ByteOrder.LITTLE_ENDIAN).int
                                bits = ByteBuffer.wrap(fmt, 14, 2)
                                    .order(ByteOrder.LITTLE_ENDIAN).short.toInt()
                            }
                        }
                        "data" -> {
                            dataBytes = size.coerceAtMost(fileLength - body).coerceAtLeast(0L)
                            break
                        }
                    }
                    // Chunks are word-aligned: an odd size is followed by one pad byte.
                    offset = body + size + (size and 1L)
                }

                if (sampleRate <= 0 || channels <= 0 || bits != 16 || dataBytes <= 0L) return 0
                val bytesPerSecond = sampleRate.toLong() * channels.toLong() * 2L
                (dataBytes * 1000L / bytesPerSecond).toInt()
            }
        } catch (e: Exception) {
            0
        }
    }

    fun readPcm16Mono(file: File): Pair<ByteArray, Int>? {        if (!file.exists()) return null
        val bytes = file.readBytes()
        if (bytes.size < 44) return null
        if (String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF") return null
        if (String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE") return null
        var offset = 12
        var sampleRate = 0
        var channels = 0
        var bits = 0
        while (offset + 8 <= bytes.size) {
            val id = String(bytes, offset, 4, Charsets.US_ASCII)
            val size = ByteBuffer.wrap(bytes, offset + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (size < 0) return null
            val body = offset + 8
            when (id) {
                "fmt " -> {
                    if (body + 16 > bytes.size) return null
                    channels = ByteBuffer.wrap(bytes, body + 2, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt()
                    sampleRate = ByteBuffer.wrap(bytes, body + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    bits = ByteBuffer.wrap(bytes, body + 14, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt()
                }
                "data" -> {
                    val end = (body + size).coerceAtMost(bytes.size)
                    if (channels != 1 || bits != 16) return null
                    return bytes.copyOfRange(body, end) to sampleRate
                }
            }
            offset = body + size + (size and 1)
        }
        return null
    }
}

/**
 * Transcribes a saved Quick Note WAV with Android's on-device recogniser, reusing the existing
 * `NativeSpeechTranscriber` (it accepts 48 kHz PCM16 and decimates to its 16 kHz pipe). No model
 * download required; the note recorder and this transcriber share the same 48 kHz format.
 */
class NoteTranscriber(
    private val context: Context,
    private val scope: CoroutineScope
) {
    suspend fun transcribe(
        file: File,
        language: String = "en",
        model: String = "Native (Android)",
        timeoutSeconds: Int = 90
    ): String? {
        if (model == MODEL_CLOUD_WHISPER) {
            return transcribeCloud(file, language)
        }
        // Reading and resampling the whole recording is disk + CPU work; it used to run on whatever
        // dispatcher the caller happened to be on (frequently Main).
        val parsed = withContext(Dispatchers.IO) {
            val read = WavPcm.readPcm16Mono(file) ?: return@withContext null
            val (rawPcm, sampleRate) = read
            WavPcm.resampleTo48k(rawPcm, sampleRate)
        } ?: return null
        val pcm = parsed
        if (pcm.size < 4_800) return null
        val spec = ZipformerModelSpec.findByModelName(model)
        // A 1:1 offline bundle defines the language; never feed English audio to the Thai model.
        val effectiveLanguage = spec?.languageCode ?: language

        val result = StringBuilder()
        val lock = Any()
        var lastPhraseAt = 0L
        val engine: TranscriberEngine = if (spec != null) {
            SherpaZipformerThaiTranscriber(scope, context, spec)
        } else {
            NativeSpeechTranscriber(scope, context)
        }
        engine.sourceLanguage = effectiveLanguage
        engine.onFinalPhrase = { phrase ->
            val cleaned = phrase.trim()
            if (cleaned.isNotEmpty()) {
                synchronized(lock) {
                    if (result.isNotEmpty()) result.append(' ')
                    result.append(cleaned)
                    lastPhraseAt = System.currentTimeMillis()
                }
            }
        }

        return try {
            withContext(Dispatchers.Main) { engine.start() }
            val startAt = System.currentTimeMillis()
            delay(400) // let the recogniser attach before the first samples

            // Feed in real time: the recogniser's pipe expects a live microphone stream, and
            // bursting the whole clip both overruns its queue and delays the final result.
            var index = 0
            val chunk = 9_600 // 100 ms at 48 kHz PCM16
            while (index < pcm.size) {
                val end = (index + chunk).coerceAtMost(pcm.size)
                engine.sendAudio(pcm.copyOfRange(index, end))
                index = end
                delay(100)
            }

            // Let the tail flush; stop() can also emit one last final phrase.
            val deadline = System.currentTimeMillis() + timeoutSeconds * 1_000L
            while (System.currentTimeMillis() < deadline) {
                delay(200)
                val text = synchronized(lock) { result.toString().trim() }
                val quietSince = synchronized(lock) { lastPhraseAt }
                if (text.isNotEmpty() && System.currentTimeMillis() - quietSince > 1_200) break
                if (System.currentTimeMillis() - startAt > ((pcm.size / 2) * 1000L / 48_000L) + 8_000L) break
            }
            withContext(Dispatchers.Main) { engine.stop() }
            delay(900)
            // Some recogniser versions only surface the text through the live transcript flow.
            val collected = synchronized(lock) { result.toString().trim() }
            val live = runCatching { engine.partialTranscript.value.trim() }.getOrDefault("")
            val best = mergeTranscripts(collected, live)
            best.ifEmpty { null }
        } finally {
            runCatching { engine.release() }
        }
    }
    /** Cloud fallback for difficult audio; uses the same OpenAI key as cloud Translate. */
    private suspend fun transcribeCloud(file: File, language: String): String? {
        // The key lives encrypted now; the plaintext copy in g1_settings is migrated away on launch.
        val key = com.jstar.g1companion.utils.SecureSecrets.getApiKey(context)
            ?: com.jstar.g1companion.utils.SecureSecrets.migrateLegacyApiKey(
                context = context,
                legacyPrefsName = "g1_settings",
                fallback = BuildConfig.OPENAI_API_KEY
            )
        if (key.isBlank()) return null
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", file.name, file.readBytes().toRequestBody("audio/wav".toMediaType()))
            .addFormDataPart("model", "whisper-1")
            .addFormDataPart("response_format", "json")
            .apply {
                if (language.isNotBlank()) addFormDataPart("language", language.take(2))
            }
            .build()
        val request = Request.Builder()
            .url("https://api.openai.com/v1/audio/transcriptions")
            .addHeader("Authorization", "Bearer $key")
            .post(body)
            .build()
        return withContext(Dispatchers.IO) {
            runCatching {
                G1HttpClient.oneShot().newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext null
                    val raw = response.body?.string() ?: return@withContext null
                    JSONObject(raw).optString("text").trim().ifBlank { null }
                }
            }.getOrNull()
        }
    }

    companion object {
        const val MODEL_CLOUD_WHISPER = "Cloud Whisper (OpenAI)"

        /**
         * Combines the final phrases with the live transcript.
         *
         * The old code picked whichever string was longer, which dropped sentences: a long note
         * whose finals and whose live transcript each covered different spans kept only one of them.
         */
        internal fun mergeTranscripts(collected: String, live: String): String {
            val a = collected.trim()
            val b = live.trim()
            if (a.isEmpty()) return b
            if (b.isEmpty()) return a
            if (a.contains(b, ignoreCase = true)) return a
            if (b.contains(a, ignoreCase = true)) return b
            if (b.startsWith(a, ignoreCase = true)) return b
            if (a.startsWith(b, ignoreCase = true)) return a
            return "$a $b"
        }
    }
}

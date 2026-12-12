package com.example.fahrplan.note

import android.content.Context
import com.example.fahrplan.transcribe.NativeSpeechTranscriber
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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
        val outSamples = (inSamples * ratio).toInt().coerceAtLeast(1)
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

    fun readPcm16Mono(file: File): Pair<ByteArray, Int>? {
        if (!file.exists()) return null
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
    suspend fun transcribe(file: File, language: String = "en", timeoutSeconds: Int = 90): String? {
        val parsed = WavPcm.readPcm16Mono(file) ?: return null
        val (rawPcm, sampleRate) = parsed
        val pcm = WavPcm.resampleTo48k(rawPcm, sampleRate)
        if (pcm.size < 4_800) return null

        val result = StringBuilder()
        val lock = Any()
        var lastPhraseAt = 0L
        val engine = NativeSpeechTranscriber(scope, context).apply {
            sourceLanguage = language
            onFinalPhrase = { phrase ->
                val cleaned = phrase.trim()
                if (cleaned.isNotEmpty()) {
                    synchronized(lock) {
                        if (result.isNotEmpty()) result.append(' ')
                        result.append(cleaned)
                        lastPhraseAt = System.currentTimeMillis()
                    }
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
            val best = when {
                collected.isEmpty() -> live
                live.isEmpty() -> collected
                live.length > collected.length -> live
                else -> collected
            }
            best.ifEmpty { null }
        } finally {
            runCatching { engine.release() }
        }
    }
}

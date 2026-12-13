package com.jstar.g1companion.audio

import android.content.Context
import android.util.Log
import com.jstar.g1companion.service.MicLoopbackController
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Developer-mode read-only 48kHz PCM16-LE mono WAV recorder for offline DSP/WER benchmarking.
 * Zero allocations and zero disk I/O when idle. Auto-stops after [maxDurationSec] seconds.
 */
class RawWavRecorder(
    private val context: Context,
    private val sampleRate: Int = 48_000,
    private val maxDurationSec: Int = 20
) {
    companion object {
        private const val TAG = "RawWavRecorder"
    }

    val isRecording = MutableStateFlow(false)
    val lastSavedFile = MutableStateFlow<String?>(null)

    private var raf: RandomAccessFile? = null
    private var activeFile: File? = null
    private var bytesWritten: Long = 0L
    private val maxBytes: Long = sampleRate.toLong() * 2L * maxDurationSec.toLong()

    @Synchronized
    fun start(source: MicLoopbackController.AudioSource): Boolean {
        if (isRecording.value) return true
        return try {
            val dir = File(context.getExternalFilesDir(null), "raw_samples").apply { mkdirs() }
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val tag = when (source) {
                MicLoopbackController.AudioSource.GLASSES -> "G1"
                MicLoopbackController.AudioSource.PHONE -> "PHONE"
                MicLoopbackController.AudioSource.BLUETOOTH -> "BT"
                MicLoopbackController.AudioSource.MIXED -> "MIXED"
            }
            val file = File(dir, "raw_${tag}_$ts.wav")
            val out = RandomAccessFile(file, "rw")
            out.setLength(0)
            out.write(ByteArray(44)) // placeholder WAV header
            raf = out
            activeFile = file
            bytesWritten = 0L
            isRecording.value = true
            Log.i(TAG, "Started raw WAV capture: ${file.absolutePath}")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start raw WAV capture", e)
            stop()
            false
        }
    }

    /** Called on capture loop â€” no-op when not recording. */
    @Synchronized
    fun offerPcm(rawPcm48k: ByteArray) {
        if (!isRecording.value) return
        val out = raf ?: return
        try {
            out.write(rawPcm48k)
            bytesWritten += rawPcm48k.size
            if (bytesWritten >= maxBytes) {
                stop()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Raw WAV write error", e)
            stop()
        }
    }

    @Synchronized
    fun stop() {
        val out = raf
        val file = activeFile
        raf = null
        activeFile = null
        if (out != null && file != null) {
            try {
                writeWavHeader(out, bytesWritten)
                out.close()
                lastSavedFile.value = file.name
                Log.i(TAG, "Saved raw WAV (${bytesWritten}B): ${file.absolutePath}")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to finalize WAV header", e)
                runCatching { out.close() }
            }
        }
        isRecording.value = false
    }

    private fun writeWavHeader(out: RandomAccessFile, dataLen: Long) {
        val totalDataLen = dataLen + 36
        val byteRate = sampleRate * 2 // 16-bit mono
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(totalDataLen.toInt())
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM chunk size
        header.putShort(1) // PCM format
        header.putShort(1) // mono
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(2) // block align
        header.putShort(16) // bits per sample
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataLen.toInt())
        out.seek(0)
        out.write(header.array())
    }
}

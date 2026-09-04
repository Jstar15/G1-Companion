package com.g1.companion.v2.sources

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.g1.companion.v2.interfaces.AudioCapturePipeline
import com.g1.companion.v2.interfaces.AudioDataListener
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class PhoneMicCapture(
    private val sampleRate: Int = 48000
) : AudioCapturePipeline {

    private val listeners = CopyOnWriteArrayList<AudioDataListener>()
    @Volatile private var isCapturing = false
    private var captureThread: Thread? = null

    override fun addListener(listener: AudioDataListener) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    override fun removeListener(listener: AudioDataListener) {
        listeners.remove(listener)
    }

    override fun isCapturing(): Boolean = isCapturing

    @SuppressLint("MissingPermission")
    override fun start() {
        if (isCapturing) return
        isCapturing = true

        captureThread = thread(start = true, name = "PhoneMicCapture-Thread") {
            val channelConfig = AudioFormat.CHANNEL_IN_MONO
            val audioEncoding = AudioFormat.ENCODING_PCM_16BIT
            val minBufferSize = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioEncoding)
            val bufferSize = (minBufferSize * 2).coerceAtLeast(4096)

            val audioRecord = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                channelConfig,
                audioEncoding,
                bufferSize
            )

            if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                Log.e("PhoneMicCapture", "AudioRecord failed to initialize")
                isCapturing = false
                return@thread
            }

            try {
                audioRecord.startRecording()
                val buffer = ByteArray(2048)

                while (isCapturing && !Thread.currentThread().isInterrupted) {
                    val bytesRead = audioRecord.read(buffer, 0, buffer.size)
                    if (bytesRead > 0) {
                        val now = System.currentTimeMillis()
                        val chunkCopy = buffer.copyOf(bytesRead)
                        for (listener in listeners) {
                            listener.onAudioData(chunkCopy, bytesRead, sampleRate, now)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("PhoneMicCapture", "Error recording audio", e)
            } finally {
                runCatching {
                    audioRecord.stop()
                    audioRecord.release()
                }
            }
        }
    }

    override fun stop() {
        isCapturing = false
        captureThread?.interrupt()
        captureThread = null
    }
}

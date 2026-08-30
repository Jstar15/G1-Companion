package com.example.fahrplan.utils

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Log
import com.example.fahrplan.cpp.Cpp

class AudioCapturePipeline(private val context: Context) {

    companion object {
        private const val TAG = "AudioCapturePipeline"
        const val SAMPLE_RATE = 48_000
        const val CHANNEL_MASK_IN = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    }

    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    val recordingBufferSize: Int by lazy {
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_MASK_IN, ENCODING)
        if (minBuffer > 0) (minBuffer * 2).coerceAtLeast(4096) else 8192
    }

    fun requestAudioFocus(
        listener: AudioManager.OnAudioFocusChangeListener,
        transientExclusive: Boolean = false
    ): Boolean {
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val gainType = if (transientExclusive) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE else AudioManager.AUDIOFOCUS_GAIN

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(gainType)
                .setOnAudioFocusChangeListener(listener)
                .build()
            audioFocusRequest = request
            audioManager?.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            audioManager?.requestAudioFocus(
                listener,
                AudioManager.STREAM_MUSIC,
                gainType
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    fun abandonAudioFocus(listener: AudioManager.OnAudioFocusChangeListener) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager?.abandonAudioFocus(listener)
        }
    }

    @SuppressLint("MissingPermission")
    fun createAudioRecord(hardwareNSEnabled: Boolean, hardwareAGCEnabled: Boolean): AudioRecord? {
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                CHANNEL_MASK_IN,
                ENCODING,
                recordingBufferSize
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize AudioRecord", e)
            return null
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            Log.e(TAG, "AudioRecord state not initialized")
            record.release()
            return null
        }

        val sessionId = record.audioSessionId
        if (NoiseSuppressor.isAvailable()) {
            try {
                NoiseSuppressor.create(sessionId)?.enabled = hardwareNSEnabled
            } catch (e: Exception) {
                Log.w(TAG, "Hardware NoiseSuppressor initialization failed", e)
            }
        }
        if (AutomaticGainControl.isAvailable()) {
            try {
                AutomaticGainControl.create(sessionId)?.enabled = hardwareAGCEnabled
            } catch (e: Exception) {
                Log.w(TAG, "Hardware AutomaticGainControl initialization failed", e)
            }
        }

        return record
    }

    fun applyDspPipeline(
        rawPcm: ByteArray,
        highPassEnabled: Boolean = true,
        rnNoiseEnabled: Boolean = true,
        deepFilterEnabled: Boolean = false,
        deepFilterStrength: Float = 0.4f,
        highPassFilter: HighPassFilter? = null,
        rnNoiseHelper: RNNoiseHelper,
        deepFilterNetHelper: DeepFilterNetHelper?,
        audioGain: Float = 1.0f
    ): ByteArray {
        val hpfBytes = if (highPassEnabled && highPassFilter != null) {
            highPassFilter.process(rawPcm)
        } else {
            rawPcm
        }
        val noiseFilteredBytes = if (rnNoiseEnabled) rnNoiseHelper.process(hpfBytes) else hpfBytes
        val deepFilteredBytes = if (deepFilterEnabled && deepFilterNetHelper != null) {
            deepFilterNetHelper.process(noiseFilteredBytes, deepFilterStrength)
        } else {
            noiseFilteredBytes
        }
        return if (audioGain != 1.0f) AudioUtils.applyGain(deepFilteredBytes, audioGain) else deepFilteredBytes
    }

    fun createLc3Decoder(): Long {
        return Cpp.createLC3Decoder(SAMPLE_RATE)
    }

    fun destroyLc3Decoder(decoderState: Long) {
        if (decoderState != 0L) {
            Cpp.destroyLC3Decoder(decoderState)
        }
    }
}

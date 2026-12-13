package com.jstar.g1companion.utils

import com.jstar.speechdsp.AudioUtils

import com.jstar.speechdsp.DeepFilterNetHelper

import com.jstar.speechdsp.RNNoiseHelper

import com.jstar.speechdsp.HighPassFilter

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Log
import com.jstar.g1companion.cpp.Cpp

class AudioCapturePipeline(private val context: Context) {

    companion object {
        private const val TAG = "AudioCapturePipeline"
        const val SAMPLE_RATE = 48_000
        const val CHANNEL_MASK_IN = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    }

    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var isBluetoothMicActive = false
    private var noiseSuppressor: NoiseSuppressor? = null
    private var automaticGainControl: AutomaticGainControl? = null

    private fun getAudioManager(): AudioManager {
        return audioManager ?: (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).also {
            audioManager = it
        }
    }

    fun getAvailableBluetoothInputDevices(): List<AudioDeviceInfo> {
        val am = getAudioManager()
        val isBtType: (Int) -> Boolean = { type ->
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.availableCommunicationDevices.filter { isBtType(it.type) }
        } else {
            am.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { isBtType(it.type) }
        }
    }

    fun startBluetoothMic(preferredDeviceId: Int? = null): AudioDeviceInfo? {
        val am = getAudioManager()
        val btDevices = getAvailableBluetoothInputDevices()
        val target = btDevices.firstOrNull { it.id == preferredDeviceId } ?: btDevices.firstOrNull()
        if (target == null) {
            Log.w(TAG, "No connected Bluetooth headphone mic found")
            return null
        }

        return try {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val ok = am.setCommunicationDevice(target)
                Log.i(TAG, "setCommunicationDevice(${target.productName}, id=${target.id}) -> $ok")
                isBluetoothMicActive = ok
            } else {
                @Suppress("DEPRECATION")
                am.startBluetoothSco()
                @Suppress("DEPRECATION")
                am.isBluetoothScoOn = true
                isBluetoothMicActive = true
                Log.i(TAG, "Started legacy Bluetooth SCO for ${target.productName}")
            }
            if (isBluetoothMicActive) {
                // AudioRecord.setPreferredDevice() requires an INPUT (source) AudioDeviceInfo,
                // whereas availableCommunicationDevices returns OUTPUT (sink) devices on Android 12+.
                val inputBtDevices = am.getDevices(AudioManager.GET_DEVICES_INPUTS).filter {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
                }
                val inputMatch = inputBtDevices.firstOrNull { it.productName == target.productName }
                    ?: inputBtDevices.firstOrNull()
                inputMatch ?: target
            } else null
        } catch (e: Exception) {
            Log.e(TAG, "Failed to route audio to Bluetooth headphone mic", e)
            stopBluetoothMic()
            null
        }
    }

    fun stopBluetoothMic() {
        if (!isBluetoothMicActive) return
        val am = getAudioManager()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                am.isBluetoothScoOn = false
                @Suppress("DEPRECATION")
                am.stopBluetoothSco()
            }
            am.mode = AudioManager.MODE_NORMAL
            Log.i(TAG, "Cleared Bluetooth headphone mic routing")
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping Bluetooth mic routing", e)
        } finally {
            isBluetoothMicActive = false
        }
    }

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
    fun createAudioRecord(
        hardwareNSEnabled: Boolean,
        hardwareAGCEnabled: Boolean,
        preferredDevice: AudioDeviceInfo? = null,
        useCommunicationSource: Boolean = false
    ): AudioRecord? {
        val source = if (useCommunicationSource) {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        } else {
            MediaRecorder.AudioSource.MIC
        }
        val record = try {
            AudioRecord(
                source,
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

        if (preferredDevice != null) {
            val routed = record.setPreferredDevice(preferredDevice)
            Log.i(TAG, "AudioRecord.setPreferredDevice(${preferredDevice.productName}) -> $routed")
        }

        val sessionId = record.audioSessionId
        // Attach-effect handles must be released by us; the platform does not free them when the
        // AudioRecord goes away, so every Start/Stop cycle used to leak two native AudioEffects.
        releaseAudioEffects()
        if (NoiseSuppressor.isAvailable()) {
            try {
                val suppressor = NoiseSuppressor.create(sessionId)
                if (suppressor != null) {
                    noiseSuppressor = suppressor
                    suppressor.enabled = hardwareNSEnabled
                }
            } catch (e: Exception) {
                Log.w(TAG, "Hardware NoiseSuppressor initialization failed", e)
            }
        }
        if (AutomaticGainControl.isAvailable()) {
            try {
                val agc = AutomaticGainControl.create(sessionId)
                if (agc != null) {
                    automaticGainControl = agc
                    agc.enabled = hardwareAGCEnabled
                }
            } catch (e: Exception) {
                Log.w(TAG, "Hardware AutomaticGainControl initialization failed", e)
            }
        }

        return record
    }

    /** Releases the hardware AudioEffect handles created for the previous AudioRecord. */
    @Synchronized
    fun releaseAudioEffects() {
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        runCatching { automaticGainControl?.release() }
        automaticGainControl = null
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

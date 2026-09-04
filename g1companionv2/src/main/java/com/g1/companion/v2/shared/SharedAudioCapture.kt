package com.g1.companion.v2.shared

import com.g1.companion.v2.interfaces.AudioCapturePipeline
import com.g1.companion.v2.interfaces.AudioDataListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

class SharedAudioCapture(
    private var activeSourcePipeline: AudioCapturePipeline? = null
) : AudioDataListener {

    private val listeners = CopyOnWriteArrayList<AudioDataListener>()

    @Volatile private var running = false
    @Volatile var audioGain: Float = 1.0f

    private val _amplitudeState = MutableStateFlow(0f)
    val amplitudeState: StateFlow<Float> = _amplitudeState.asStateFlow()

    fun setSource(pipeline: AudioCapturePipeline) {
        if (activeSourcePipeline === pipeline) return

        val wasRunning = running
        if (wasRunning) {
            stop()
        }

        activeSourcePipeline?.removeListener(this)
        activeSourcePipeline = pipeline
        activeSourcePipeline?.addListener(this)

        if (wasRunning) {
            start()
        }
    }

    fun addListener(listener: AudioDataListener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener)
        }
    }

    fun removeListener(listener: AudioDataListener) {
        listeners.remove(listener)
    }

    fun start() {
        running = true
        activeSourcePipeline?.addListener(this)
        activeSourcePipeline?.start()
    }

    fun stop() {
        running = false
        _amplitudeState.value = 0f
        activeSourcePipeline?.stop()
    }

    fun isCapturing(): Boolean = running && (activeSourcePipeline?.isCapturing() == true)

    override fun onAudioData(data: ByteArray, bytesRead: Int, sampleRate: Int, timestamp: Long) {
        if (!running || bytesRead <= 0) return

        val end = (bytesRead - 1).coerceAtMost(data.size - 1)

        // Apply software gain multiplier if set > 1.0x
        if (audioGain != 1.0f) {
            for (i in 0 until end step 2) {
                val low = data[i].toInt() and 0xFF
                val high = data[i + 1].toInt()
                val sample = (high shl 8) or low
                val scaled = (sample.toShort().toInt() * audioGain).toInt().coerceIn(-32768, 32767)
                data[i] = (scaled and 0xFF).toByte()
                data[i + 1] = ((scaled ushr 8) and 0xFF).toByte()
            }
        }

        var maxSample = 0
        for (i in 0 until end step 2) {
            val low = data[i].toInt() and 0xFF
            val high = data[i + 1].toInt()
            val sample = (high shl 8) or low
            val absSample = abs(sample.toShort().toInt())
            if (absSample > maxSample) {
                maxSample = absSample
            }
        }

        val rawAmp = (maxSample / 32768.0f)
        val boostedAmp = (rawAmp * 2.5f).coerceIn(0f, 1f)
        _amplitudeState.value = boostedAmp

        for (listener in listeners) {
            listener.onAudioData(data, bytesRead, sampleRate, timestamp)
        }
    }
}

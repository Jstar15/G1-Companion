package com.g1.companion.v2.sources

import android.util.Log
import com.g1.companion.v2.core.G1Repository
import com.g1.companion.v2.cpp.Cpp
import com.g1.companion.v2.interfaces.AudioCapturePipeline
import com.g1.companion.v2.interfaces.AudioDataListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList

class G1GlassesMicCapture(
    private val repository: G1Repository,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO)
) : AudioCapturePipeline {

    private val listeners = CopyOnWriteArrayList<AudioDataListener>()
    @Volatile private var isCapturing = false
    private var job: Job? = null
    private var lc3DecoderState: Long = 0L

    override fun addListener(listener: AudioDataListener) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    override fun removeListener(listener: AudioDataListener) {
        listeners.remove(listener)
    }

    override fun isCapturing(): Boolean = isCapturing

    override fun start() {
        if (isCapturing) return
        isCapturing = true

        runCatching {
            lc3DecoderState = Cpp.createLC3Decoder(16000)
        }

        job = scope.launch {
            while (isActive && isCapturing) {
                val micFlow = repository.getMicDataFlow()
                if (micFlow != null) {
                    micFlow.collect { lc3Packet ->
                        if (!isCapturing) return@collect
                        val pcmData = runCatching {
                            Cpp.decodeLC3(lc3DecoderState, lc3Packet, 16000)
                        }.getOrNull()

                        if (pcmData != null && pcmData.isNotEmpty()) {
                            val now = System.currentTimeMillis()
                            for (listener in listeners) {
                                listener.onAudioData(pcmData, pcmData.size, 16000, now)
                            }
                        }
                    }
                } else {
                    delay(500)
                }
            }
        }
    }

    override fun stop() {
        isCapturing = false
        job?.cancel()
        job = null
        if (lc3DecoderState != 0L) {
            runCatching {
                Cpp.destroyLC3Decoder(lc3DecoderState)
            }
            lc3DecoderState = 0L
        }
    }
}

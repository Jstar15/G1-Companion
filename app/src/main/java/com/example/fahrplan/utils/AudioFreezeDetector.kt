package com.example.fahrplan.manager

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

class AudioFreezeDetector(
    private val amplitude: StateFlow<Float>,
    private val timeoutMs: Long = 2500L,
    private val minimumAmplitude: Float = 0.0015f,
    private val changeThreshold: Float = 0.0005f,
    private val onAudioFailed: () -> Unit
) {

    private var job: Job? = null

    @Volatile
    private var lastAmplitude = 0f

    @Volatile
    private var lastChangeAt = 0L

    @Volatile
    private var verified = false

    @Volatile
    private var startedAt = 0L

    fun start(scope: CoroutineScope) {
        stop()

        verified = false
        lastAmplitude = 0f
        startedAt = System.currentTimeMillis()
        lastChangeAt = startedAt

        job = scope.launch {
            while (isActive) {
                delay(250)

                val now = System.currentTimeMillis()
                val value = amplitude.value

                if (!verified) {
                    if (value >= minimumAmplitude) {
                        verified = true
                        lastAmplitude = value
                        lastChangeAt = now
                    } else if (now - startedAt >= timeoutMs) {
                        onAudioFailed()
                        break
                    }

                    continue
                }

                if (abs(value - lastAmplitude) >= changeThreshold) {
                    lastChangeAt = now
                }

                lastAmplitude = value

                if (now - lastChangeAt >= timeoutMs) {
                    onAudioFailed()
                    break
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }
}
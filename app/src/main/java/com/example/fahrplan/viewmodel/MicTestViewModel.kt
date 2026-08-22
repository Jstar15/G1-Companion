package com.example.fahrplan.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fahrplan.manager.MicLoopbackManager
import com.example.fahrplan.repository.G1Repository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

class MicTestViewModel(
    application: Application,
    private val repository: G1Repository,
    private val settings: SettingsViewModel
) : AndroidViewModel(application) {

    val micLoopbackManager = MicLoopbackManager(application, viewModelScope)
    private var testDisplayJob: Job? = null

    fun startMicRecording() {
        val g1 = repository.connectedG1
        if (settings.audioSource.value == MicLoopbackManager.AudioSource.GLASSES && g1 != null) {
            viewModelScope.launch {
                g1.startEvenAIMode()
                micLoopbackManager.glassesMicFlow = g1.micData
                micLoopbackManager.startRecording()
            }
        } else {
            micLoopbackManager.startRecording()
        }

        testDisplayJob?.cancel()
        testDisplayJob = viewModelScope.launch {
            val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
            while (this.isActive) {
                val randomText = (1..5).map { chars.random() }.joinToString("")
                repository.displayManager.enqueue("REC: $randomText")
                delay(2000.milliseconds)
            }
        }
    }

    fun stopMicRecording() {
        micLoopbackManager.stopRecording()
        testDisplayJob?.cancel()
        testDisplayJob = null
        if (settings.audioSource.value == MicLoopbackManager.AudioSource.GLASSES) {
            viewModelScope.launch { repository.connectedG1?.stopEvenAIMode() }
        }
    }

    fun startMicPlayback() = micLoopbackManager.startPlayback()
    fun stopMicPlayback() = micLoopbackManager.stopPlayback()
}
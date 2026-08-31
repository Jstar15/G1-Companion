package com.example.fahrplan.transcribe

import kotlinx.coroutines.flow.StateFlow

interface TranscriberEngine {
    var apiKey: String
    var vadSensitivity: String
    var isCloudVadEnabled: Boolean
    var model: String
    var vadSilenceFrames: Int
    var sourceLanguage: String
    var onFinalPhrase: ((String) -> Unit)?
    val shouldBypassNoiseReduction: Boolean

    val isConnected: StateFlow<Boolean>
    val isLocalInitializing: StateFlow<Boolean>
    val partialTranscript: StateFlow<String>
    val error: StateFlow<String?>
    val amplitude: StateFlow<Float>

    fun start()
    fun sendAudio(pcm: ByteArray)
    fun commitAudio()
    fun updateLiveText(newText: String)
    fun clearLive()
    fun stop()
    fun release()
}

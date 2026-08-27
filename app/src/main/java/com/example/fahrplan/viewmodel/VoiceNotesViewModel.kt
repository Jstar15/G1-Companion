package com.example.fahrplan.viewmodel

import android.app.Application
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fahrplan.manager.MicLoopbackManager
import com.example.fahrplan.repository.G1Repository
import com.example.fahrplan.core.G1Event
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds

data class VoiceNote(
    val file: File,
    val name: String,
    val duration: String,
    val durationMs: Int,
    val timestamp: Long
)

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceNotesViewModel(
    application: Application,
    private val repository: G1Repository,
    private val settings: SettingsViewModel
) : AndroidViewModel(application) {

    val micLoopbackManager = MicLoopbackManager(application, viewModelScope)
    private var testDisplayJob: Job? = null

    val detectedEvents = micLoopbackManager.detectedEvents
    
    val rnNoiseEnabled = settings.isRNNoiseEnabled
    val deepFilterEnabled = settings.isDeepFilterEnabled

    private val _voiceNotes = MutableStateFlow<List<VoiceNote>>(emptyList())
    val voiceNotes = _voiceNotes.asStateFlow()

    // Error handling state for UI feedback
    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage = _errorMessage.asStateFlow()

    // Player state
    private var mediaPlayer: MediaPlayer? = null
    private val _currentPlayingNote = MutableStateFlow<VoiceNote?>(null)
    val currentPlayingNote = _currentPlayingNote.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying = _isPlaying.asStateFlow()

    private val _playbackPosition = MutableStateFlow(0)
    val playbackPosition = _playbackPosition.asStateFlow()

    private val handler = Handler(Looper.getMainLooper())
    private val updateProgressAction = object : Runnable {
        override fun run() {
            mediaPlayer?.let {
                if (it.isPlaying) {
                    _playbackPosition.value = it.currentPosition
                    handler.postDelayed(this, 100)
                }
            }
        }
    }

    init {
        // Always default to PHONE when this page is loaded
        settings.setAudioSource(MicLoopbackManager.AudioSource.PHONE)

        refreshVoiceNotes()

        settings.audioGain
            .onEach { gain -> micLoopbackManager.audioGain = gain }
            .launchIn(viewModelScope)

        settings.isRNNoiseEnabled
            .onEach { enabled -> micLoopbackManager.rnNoiseEnabled = enabled }
            .launchIn(viewModelScope)

        settings.isDeepFilterEnabled
            .onEach { enabled -> micLoopbackManager.deepFilterEnabled = enabled }
            .launchIn(viewModelScope)

        settings.deepFilterStrength
            .onEach { strength -> micLoopbackManager.deepFilterStrength = strength }
            .launchIn(viewModelScope)

        settings.isHardwareNSEnabled
            .onEach { enabled -> micLoopbackManager.hardwareNSEnabled = enabled }
            .launchIn(viewModelScope)

        settings.isHardwareAGCEnabled
            .onEach { enabled -> micLoopbackManager.hardwareAGCEnabled = enabled }
            .launchIn(viewModelScope)

        settings.yamnetThreshold
            .onEach { threshold -> micLoopbackManager.yamnetThreshold = threshold }
            .launchIn(viewModelScope)

        viewModelScope.launch {
            repository.isConnected.flatMapLatest { isConnected ->
                if (isConnected) {
                    repository.connectedG1?.deviceEvents ?: emptyFlow()
                } else {
                    emptyFlow()
                }
            }.collect { event ->
                if (event is G1Event.OpenDashboard) {
                    delay(500)
                    startMicRecording()
                }else if (event is G1Event.TouchpadDoubleTap){
                    stopMicRecording()
                }else if (event is G1Event.TouchpadTripleTap){
                    stopMicRecording()
                }
            }
        }
    }

    fun refreshVoiceNotes() {
        viewModelScope.launch {
            val files = micLoopbackManager.getVoiceNotes()
            val notes = files.map { file ->
                val durationMs = getDuration(file)
                VoiceNote(
                    file = file,
                    name = file.nameWithoutExtension,
                    duration = formatDuration(durationMs),
                    durationMs = durationMs,
                    timestamp = file.lastModified()
                )
            }
            _voiceNotes.value = notes
        }
    }

    private fun getDuration(file: File): Int {
        val player = MediaPlayer()
        return try {
            player.setDataSource(file.absolutePath)
            player.prepare()
            val duration = player.duration
            player.release()
            duration
        } catch (e: Exception) {
            Log.e("VoiceNotesViewModel", "Error getting duration", e)
            0
        }
    }

    private fun formatDuration(ms: Int): String {
        val minutes = TimeUnit.MILLISECONDS.toMinutes(ms.toLong())
        val seconds = TimeUnit.MILLISECONDS.toSeconds(ms.toLong()) % 60
        return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
    }

    fun startMicRecording() {
        val g1 = repository.connectedG1
        val source = settings.audioSource.value
        micLoopbackManager.activeSource = source

        if (source == MicLoopbackManager.AudioSource.GLASSES && g1 != null) {
            viewModelScope.launch {
                try {
                    // Open EvenAimodeToActivate the microphone // Hack
                    g1.setMicrophoneHeadLift(true)
                    g1.startEvenAIMode()

                    val text = mutableListOf<String>("Start Voice Recorder..")
                    g1.displayTextPage(text)

                    micLoopbackManager.glassesMicFlow = g1.micData

                    // Wait up to 3 seconds for the first packet to arrive
                    val firstPacket = withTimeoutOrNull(1500) {
                        g1.micData.first()
                    }

                    if (firstPacket == null) {
                        Log.e("VoiceNotesViewModel", "Glasses microphone failed to emit initial packets.")
                        _errorMessage.value = "Recording failed: No audio received from glasses."
                        g1.stopEvenAIMode()
                        return@launch
                    }

                    // Packets confirmed, safe to start recording
                    micLoopbackManager.startRecording()
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    Log.e("VoiceNotesViewModel", "Error starting recording", e)
                    _errorMessage.value = "Error starting recording: ${e.localizedMessage ?: "Unknown error"}"
                    g1.stopEvenAIMode()
                }
            }
        } else {
            micLoopbackManager.startRecording()
        }

        testDisplayJob?.cancel()
    }

    fun clearError() {
        _errorMessage.value = null
    }

    fun stopMicRecording() {
        viewModelScope.launch {
            val source = micLoopbackManager.activeSource
            micLoopbackManager.stopRecording()
            testDisplayJob?.cancel()
            testDisplayJob = null
            if (source == MicLoopbackManager.AudioSource.GLASSES) {
                repository.connectedG1?.stopEvenAIMode()
            }
            // Wait a bit for the file to be saved/converted
            delay(500)
            refreshVoiceNotes()
        }
    }

    fun playNote(note: VoiceNote) {
        if (_currentPlayingNote.value == note && mediaPlayer != null) {
            if (mediaPlayer?.isPlaying == true) {
                mediaPlayer?.pause()
                _isPlaying.value = false
                handler.removeCallbacks(updateProgressAction)
            } else {
                mediaPlayer?.start()
                _isPlaying.value = true
                handler.post(updateProgressAction)
            }
            return
        }

        stopPlayback()

        mediaPlayer = MediaPlayer().apply {
            try {
                setDataSource(note.file.absolutePath)
                prepare()
                setOnCompletionListener {
                    _isPlaying.value = false
                    _playbackPosition.value = 0
                    handler.removeCallbacks(updateProgressAction)
                }
                start()
            } catch (e: Exception) {
                Log.e("VoiceNotesViewModel", "Error playing note", e)
            }
        }
        _currentPlayingNote.value = note
        _isPlaying.value = true
        handler.post(updateProgressAction)
    }

    fun seekTo(position: Int) {
        mediaPlayer?.seekTo(position)
        _playbackPosition.value = position
    }

    fun stopPlayback() {
        mediaPlayer?.stop()
        mediaPlayer?.release()
        mediaPlayer = null
        _isPlaying.value = false
        _currentPlayingNote.value = null
        _playbackPosition.value = 0
        handler.removeCallbacks(updateProgressAction)
    }

    fun renameNote(note: VoiceNote, newName: String) {
        val newFile = micLoopbackManager.renameVoiceNote(note.file, newName)
        if (newFile != null) {
            refreshVoiceNotes()
        }
    }

    fun deleteNote(note: VoiceNote) {
        if (micLoopbackManager.deleteVoiceNote(note.file)) {
            if (_currentPlayingNote.value == note) {
                stopPlayback()
            }
            refreshVoiceNotes()
        }
    }

    fun toggleRnNoise() {
        settings.setRNNoiseEnabled(!settings.isRNNoiseEnabled.value)
    }

    fun toggleDeepFilter() {
        settings.setDeepFilterEnabled(!settings.isDeepFilterEnabled.value)
    }

    override fun onCleared() {
        super.onCleared()
        stopPlayback()
        micLoopbackManager.release()
    }
}
package com.example.fahrplan.viewmodel

import android.app.Application
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fahrplan.controller.MicLoopbackController
import com.example.fahrplan.core.G1Event
import com.example.fahrplan.repository.G1Repository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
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

    val micLoopbackController = MicLoopbackController(application, viewModelScope)
    private var testDisplayJob: Job? = null

    val detectedEvents = micLoopbackController.detectedEvents
    
    val rnNoiseEnabled = settings.isRNNoiseEnabled
    val deepFilterEnabled = settings.isDeepFilterEnabled

    private val _voiceNotes = MutableStateFlow<List<VoiceNote>>(emptyList())
    val voiceNotes = _voiceNotes.asStateFlow()

    // Note transcripts (auto-transcribed after each recording) and the in-flight set.
    private val transcriptsStore = com.example.fahrplan.ui2.data.NoteTranscripts(application)
    private val noteTranscriber = com.example.fahrplan.note.NoteTranscriber(application, viewModelScope)
    private val _transcripts = MutableStateFlow(transcriptsStore.all())
    val transcripts = _transcripts.asStateFlow()
    private val _transcribing = MutableStateFlow<Set<String>>(emptySet())
    val transcribing = _transcribing.asStateFlow()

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
        settings.setAudioSource(MicLoopbackController.AudioSource.PHONE)

        refreshVoiceNotes()

        settings.audioGain
            .onEach { gain -> micLoopbackController.audioGain = gain }
            .launchIn(viewModelScope)

        settings.isHighPassEnabled
            .onEach { enabled -> micLoopbackController.highPassEnabled = enabled }
            .launchIn(viewModelScope)

        settings.isRNNoiseEnabled
            .onEach { enabled -> micLoopbackController.rnNoiseEnabled = enabled }
            .launchIn(viewModelScope)

        settings.isDeepFilterEnabled
            .onEach { enabled -> micLoopbackController.deepFilterEnabled = enabled }
            .launchIn(viewModelScope)

        settings.deepFilterStrength
            .onEach { strength -> micLoopbackController.deepFilterStrength = strength }
            .launchIn(viewModelScope)

        settings.isHardwareNSEnabled
            .onEach { enabled -> micLoopbackController.hardwareNSEnabled = enabled }
            .launchIn(viewModelScope)

        settings.isHardwareAGCEnabled
            .onEach { enabled -> micLoopbackController.hardwareAGCEnabled = enabled }
            .launchIn(viewModelScope)

        settings.yamnetThreshold
            .onEach { threshold -> micLoopbackController.yamnetThreshold = threshold }
            .launchIn(viewModelScope)

        viewModelScope.launch {
            repository.isConnected.flatMapLatest { isConnected ->
                if (isConnected) {
                    repository.connectedG1?.quickNoteEvents ?: emptyFlow()
                } else {
                    emptyFlow()
                }
            }.collect { isPressed ->
                if (isPressed) {
                    if (micLoopbackController.isRecording.value) {
                        stopMicRecording()
                    } else {
                        startMicRecording()
                    }
                }
            }
        }
    }

    fun refreshVoiceNotes() {
        val files = micLoopbackController.getVoiceNotes()
        val notes = files.map { file ->
            val durationMs = getWavDuration(file)
            val durationStr = formatDuration(durationMs)
            VoiceNote(
                file = file,
                name = file.nameWithoutExtension,
                duration = durationStr,
                durationMs = durationMs,
                timestamp = file.lastModified()
            )
        }
        _voiceNotes.value = notes
    }

    private fun getWavDuration(file: File): Int {
        return try {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
            }
            val duration = mp.duration
            mp.release()
            duration
        } catch (e: Exception) {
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

        // Quick Note is listened back by a human, not fed to the ASR gain ladder. The shared
        // settings gain defaults to 100x for ASR and hard-clips normal speech, which made notes
        // sound distorted. Use natural gain and keep only the gentle hardware/HPF stages.
        micLoopbackController.notePlaybackMode = true
        micLoopbackController.audioGain = 3.0f
        micLoopbackController.highPassEnabled = true
        micLoopbackController.rnNoiseEnabled = false
        micLoopbackController.deepFilterEnabled = false
        micLoopbackController.hardwareNSEnabled = true
        micLoopbackController.hardwareAGCEnabled = true

        if (source == MicLoopbackController.AudioSource.GLASSES && g1 != null) {
            viewModelScope.launch {
                try {
                    g1.setMicrophoneHeadLift(true)
                    g1.startEvenAIMode()

                    if (settings.streamToGlasses.value) {
                        repository.displayManager.clear()
                        repository.displayManager.enqueue("Start Voice Recorder..")
                    }
                    micLoopbackController.activeSource = source
                    micLoopbackController.glassesMicFlow = g1.micData

                    val firstPacket = withTimeoutOrNull(1500) {
                        g1.micData.first()
                    }

                    if (firstPacket == null) {
                        Log.e("VoiceNotesViewModel", "Glasses microphone failed to emit initial packets.")
                        _errorMessage.value = "Recording failed: No audio received from glasses."
                        g1.stopEvenAIMode()
                        return@launch
                    }

                    micLoopbackController.startRecording()
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    Log.e("VoiceNotesViewModel", "Error starting recording", e)
                    _errorMessage.value = "Error starting recording: ${e.localizedMessage ?: "Unknown error"}"
                    g1.stopEvenAIMode()
                }
            }
        } else {
            micLoopbackController.startRecording()
        }

        testDisplayJob?.cancel()
    }

    fun clearError() {
        _errorMessage.value = null
    }

    fun stopMicRecording() {
        viewModelScope.launch {
            val source = micLoopbackController.activeSource
            val existing = _voiceNotes.value.map { it.name }.toSet()
            micLoopbackController.stopRecording()
            testDisplayJob?.cancel()
            testDisplayJob = null
            if (source == MicLoopbackController.AudioSource.GLASSES) {
                repository.connectedG1?.stopEvenAIMode()
            }
            delay(500)
            refreshVoiceNotes()
            // Transcribe only the note that was just created, with the Quick Note language/model.
            val prefs = com.example.fahrplan.ui2.data.UiPrefs(getApplication())
            if (prefs.autoTranscribeNotes) {
                _voiceNotes.value
                    .filter { it.name !in existing && it.name !in _transcripts.value.keys }
                    .maxByOrNull { it.timestamp }
                    ?.let { note -> transcribeNote(note) }
            }
        }
    }

    /** Removes every stored transcript (Quick Note settings). */
    fun clearTranscripts() {
        transcriptsStore.clear()
        _transcripts.value = emptyMap()
    }

    /** Transcribes [note] (on device) and stores the text so the title can be derived from it. */
    fun transcribeNote(note: VoiceNote) {
        val key = note.file.name
        if (key in _transcribing.value) return
        if (_transcripts.value.containsKey(key)) return
        _transcribing.value = _transcribing.value + key
        viewModelScope.launch {
            val prefs = com.example.fahrplan.ui2.data.UiPrefs(getApplication())
            val apiKey = getApplication<android.app.Application>()
                .getSharedPreferences("g1_settings", android.content.Context.MODE_PRIVATE)
                .getString("api_key", com.example.fahrplan.BuildConfig.OPENAI_API_KEY)
                .orEmpty()
            // Native SODA file-feeding is slow and often returns an empty final. For the Native
            // choice, try Cloud Whisper first when a key exists; offline bundles stay local-first.
            var text = if (prefs.quickNoteAsrModel == "Native (Android)" && apiKey.isNotBlank()) {
                noteTranscriber.transcribe(
                    note.file,
                    language = prefs.quickNoteLanguage,
                    model = com.example.fahrplan.note.NoteTranscriber.MODEL_CLOUD_WHISPER
                )
            } else {
                null
            }
            if (text.isNullOrBlank()) {
                text = noteTranscriber.transcribe(
                    note.file,
                    language = prefs.quickNoteLanguage,
                    model = prefs.quickNoteAsrModel
                )
            }
            if (text.isNullOrBlank() &&
                prefs.quickNoteAsrModel != com.example.fahrplan.note.NoteTranscriber.MODEL_CLOUD_WHISPER
            ) {
                text = noteTranscriber.transcribe(
                    note.file,
                    language = prefs.quickNoteLanguage,
                    model = com.example.fahrplan.note.NoteTranscriber.MODEL_CLOUD_WHISPER
                )
            }
            if (!text.isNullOrBlank()) {
                transcriptsStore.put(key, text)
                _transcripts.value = transcriptsStore.all()
            }
            _transcribing.value = _transcribing.value - key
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

        try {
            mediaPlayer = MediaPlayer().apply {
                setDataSource(note.file.absolutePath)
                prepare()
                setOnCompletionListener {
                    _isPlaying.value = false
                    _playbackPosition.value = 0
                    handler.removeCallbacks(updateProgressAction)
                }
                start()
            }
            _currentPlayingNote.value = note
            _isPlaying.value = true
            handler.post(updateProgressAction)
        } catch (e: Exception) {
            Log.e("VoiceNotesViewModel", "Error playing audio", e)
        }
    }

    fun seekTo(position: Int) {
        mediaPlayer?.let {
            it.seekTo(position)
            _playbackPosition.value = position
        }
    }

    fun stopPlayback() {
        mediaPlayer?.let {
            if (it.isPlaying) {
                it.stop()
            }
            it.release()
        }
        mediaPlayer = null
        _currentPlayingNote.value = null
        _isPlaying.value = false
        _playbackPosition.value = 0
        handler.removeCallbacks(updateProgressAction)
    }

    fun renameNote(note: VoiceNote, newName: String) {
        val newFile = micLoopbackController.renameVoiceNote(note.file, newName)
        if (newFile != null) {
            transcriptsStore.rename(note.file.name, newFile.name)
            _transcripts.value = transcriptsStore.all()
            refreshVoiceNotes()
        }
    }

    fun deleteNote(note: VoiceNote) {
        if (micLoopbackController.deleteVoiceNote(note.file)) {
            if (_currentPlayingNote.value == note) {
                stopPlayback()
            }
            transcriptsStore.remove(note.file.name)
            _transcripts.value = transcriptsStore.all()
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
        micLoopbackController.release()
    }
}

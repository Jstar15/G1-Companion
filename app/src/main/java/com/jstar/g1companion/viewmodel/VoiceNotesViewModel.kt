package com.jstar.g1companion.viewmodel

import android.app.Application
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jstar.g1companion.service.MicLoopbackController
import com.jstar.g1companion.core.G1Event
import com.jstar.g1companion.download.ZipformerModelSpec
import com.jstar.g1companion.repository.G1Repository
import com.jstar.g1companion.transcribe.CloudWhisperTranscriber
import com.jstar.g1companion.transcribe.NativeSpeechTranscriber
import com.jstar.g1companion.transcribe.SherpaZipformerThaiTranscriber
import com.jstar.g1companion.transcribe.TranscriberEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

/**
 * Stable id for a quick note, used by the list rows and the `ui_note_detail/{noteId}` route.
 *
 * The path hash used before changed as soon as the note was renamed, so the detail screen could no
 * longer find its note and popped the user back to the list mid-rename. A rename preserves the file's
 * modification time, so the timestamp survives it.
 */
fun noteStableId(note: VoiceNote): Long = note.timestamp

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceNotesViewModel(
    application: Application,
    private val repository: G1Repository,
    private val settings: SettingsViewModel
) : AndroidViewModel(application) {

    val micLoopbackController = MicLoopbackController(application, viewModelScope)
    private var liveNoteEngine: TranscriberEngine? = null
    private var liveNoteCollectJob: Job? = null
    private val liveNoteText = StringBuilder()
    private var liveNotePartial = ""
    private val liveNoteLock = Any()

    val detectedEvents = micLoopbackController.detectedEvents
    
    val rnNoiseEnabled = settings.isRNNoiseEnabled
    val deepFilterEnabled = settings.isDeepFilterEnabled

    private val _voiceNotes = MutableStateFlow<List<VoiceNote>>(emptyList())
    val voiceNotes = _voiceNotes.asStateFlow()

    // Note transcripts (auto-transcribed after each recording) and the in-flight set.
    private val transcriptsStore = com.jstar.g1companion.ui2.data.NoteTranscripts(application)
    private val noteTranscriber = com.jstar.g1companion.note.NoteTranscriber(application, viewModelScope)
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

    /**
     * Duration of a WAV from its header.
     *
     * The old implementation built a [MediaPlayer] per note and `prepare()`d it, which touches the
     * codec and the file on whatever thread refreshed the list. Reading the fmt/data chunk sizes is
     * a couple of byte reads and cannot fail on a codec.
     *
     * It now skips the PCM payload entirely: [com.jstar.g1companion.note.WavPcm.readPcm16Mono] loads
     * and copies the whole recording, which was two full copies of every note just to render a label.
     */
    private fun getWavDuration(file: File): Int =
        com.jstar.g1companion.note.WavPcm.readDurationMs(file)

    private fun formatDuration(ms: Int): String {
        val minutes = TimeUnit.MILLISECONDS.toMinutes(ms.toLong())
        val seconds = TimeUnit.MILLISECONDS.toSeconds(ms.toLong()) % 60
        return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
    }

    /**
     * Start a live recognizer on the recorder's processed PCM. The WAV remains the original
     * recording, while final phrases accumulate so stop() does not need a second batch pass.
     */
    private fun startLiveNoteTranscription() {
        val prefs = com.jstar.g1companion.ui2.data.UiPrefs(getApplication())
        if (!prefs.autoTranscribeNotes) return
        if (liveNoteEngine != null) return
        val model = prefs.quickNoteAsrModel
        val language = prefs.quickNoteLanguage
        val spec = ZipformerModelSpec.findByModelName(model)
        val apiKey = com.jstar.g1companion.utils.SecureSecrets.getApiKey(getApplication())
            ?: com.jstar.g1companion.utils.SecureSecrets.migrateLegacyApiKey(
                context = getApplication(),
                legacyPrefsName = "g1_settings",
                fallback = com.jstar.g1companion.BuildConfig.OPENAI_API_KEY
            )
        // Respect the user's selected engine for the live pass. Native is the offline default; only
        // an explicit Cloud Whisper selection streams to the cloud.
        val useCloudLive = model == com.jstar.g1companion.note.NoteTranscriber.MODEL_CLOUD_WHISPER
        val engine: TranscriberEngine = when {
            useCloudLive -> CloudWhisperTranscriber(viewModelScope, apiKey)
            spec != null -> SherpaZipformerThaiTranscriber(viewModelScope, getApplication(), spec)
            model.startsWith("Native", ignoreCase = true) ->
                NativeSpeechTranscriber(viewModelScope, getApplication())
            else -> CloudWhisperTranscriber(viewModelScope, apiKey)
        }
        engine.sourceLanguage = spec?.languageCode ?: language
        engine.onFinalPhrase = { phrase ->
            val clean = phrase.trim()
            if (clean.isNotEmpty()) {
                Log.i("VoiceNotesViewModel", "live note phrase=$clean")
                synchronized(liveNoteLock) {
                    if (liveNoteText.isNotEmpty()) liveNoteText.append(' ')
                    liveNoteText.append(clean)
                }
            }
        }
        synchronized(liveNoteLock) {
            liveNoteText.clear()
            liveNotePartial = ""
        }
        liveNoteEngine = engine
        Log.i("VoiceNotesViewModel", "Live note engine=${engine.model} lang=${engine.sourceLanguage}")
        liveNoteCollectJob = viewModelScope.launch {
            val frames = micLoopbackController.pcmFrames
            val queued = ArrayDeque<ByteArray>()
            var ready = false
            launch {
                frames.collect { frame ->
                    if (ready) {
                        engine.sendAudio(frame)
                    } else {
                        synchronized(queued) { queued.add(frame) }
                    }
                }
            }
            launch {
                engine.partialTranscript.collect { partial ->
                    if (partial.isNotBlank()) {
                        synchronized(liveNoteLock) { liveNotePartial = partial.trim() }
                    }
                }
            }
            withContext(Dispatchers.Main) {
                runCatching { engine.start() }
            }
            // CloudWhisper/Native attach asynchronously; hold the first ~2.5 s so no words are lost.
            val deadline = System.currentTimeMillis() + 2_500L
            while (!engine.isConnected.value && System.currentTimeMillis() < deadline) {
                delay(50)
            }
            val pending = synchronized(queued) {
                ready = true
                queued.toList().also { queued.clear() }
            }
            Log.i(
                "VoiceNotesViewModel",
                "Live note flushed ${pending.size} frames connected=${engine.isConnected.value} err=${engine.error.value}"
            )
            for (frame in pending) engine.sendAudio(frame)
        }
    }

    private suspend fun finishLiveNoteTranscription(): String {
        val engine = liveNoteEngine ?: return ""
        val immediate = synchronized(liveNoteLock) {
            liveNoteText.toString().trim().ifBlank { liveNotePartial.trim() }
        }
        withContext(Dispatchers.Main) {
            runCatching { engine.commitAudio() }
        }
        // Cloud realtime emits final deltas after commit; local engines already have the phrase.
        val commitWaitMs = if (engine is CloudWhisperTranscriber) 1_200L else 250L
        delay(commitWaitMs)
        withContext(Dispatchers.Main) {
            runCatching { engine.stop() }
        }
        delay(150)
        val text = synchronized(liveNoteLock) {
            liveNoteText.toString().trim().ifBlank {
                liveNotePartial.trim().ifBlank { immediate }
            }
        }
        Log.i("VoiceNotesViewModel", "live note finish text='$text'")
        liveNoteCollectJob?.cancel()
        liveNoteCollectJob = null
        runCatching { engine.release() }
        liveNoteEngine = null
        synchronized(liveNoteLock) {
            liveNoteText.clear()
            liveNotePartial = ""
        }
        return text
    }

    fun startMicRecording() {
        // Refuse to start when the selected offline ASR model is not installed: the note would be
        // recorded into a live transcript that can never appear. The red banner tells the user where
        // to download it (they can still switch to Native/Cloud and record immediately).
        val quickNotePrefs = com.jstar.g1companion.ui2.data.UiPrefs(getApplication())
        com.jstar.g1companion.download.ModelReadinessMessage
            .asrMessage(getApplication(), quickNotePrefs.quickNoteAsrModel)?.let { message ->
                _errorMessage.value = message
                return
            }
        _errorMessage.value = null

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

        startLiveNoteTranscription()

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
    }

    fun clearError() {
        _errorMessage.value = null
    }

    fun stopMicRecording() {
        viewModelScope.launch {
            val source = micLoopbackController.activeSource
            val existing = _voiceNotes.value.map { it.name }.toSet()
            // Stop the recorder FIRST so the green listening indicator ends with the audio. The
            // live transcriber already holds the phrases; it is finalized below, never restarted.
            micLoopbackController.stopRecording()
            if (source == MicLoopbackController.AudioSource.GLASSES) {
                repository.connectedG1?.stopEvenAIMode()
            }
            val liveText = finishLiveNoteTranscription()
            delay(500)
            refreshVoiceNotes()
            // One pipeline: live text is saved with the audio. No post-stop batch recognizer and no
            // second "transcribing" pass; a missing live transcript can be retried from the note.
            val prefs = com.jstar.g1companion.ui2.data.UiPrefs(getApplication())
            if (prefs.autoTranscribeNotes) {
                val newNote = _voiceNotes.value
                    .filter { it.name !in existing && it.name !in _transcripts.value.keys }
                    .maxByOrNull { it.timestamp }
                if (newNote != null && liveText.isNotBlank()) {
                    transcriptsStore.put(newNote.file.name, liveText)
                    _transcripts.value = transcriptsStore.all()
                }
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
            val prefs = com.jstar.g1companion.ui2.data.UiPrefs(getApplication())
            val apiKey = com.jstar.g1companion.utils.SecureSecrets.getApiKey(getApplication())
                ?: com.jstar.g1companion.utils.SecureSecrets.migrateLegacyApiKey(
                    context = getApplication(),
                    legacyPrefsName = "g1_settings",
                    fallback = com.jstar.g1companion.BuildConfig.OPENAI_API_KEY
                )
            // The chosen engine runs first. An offline bundle (Zipformer) is never silently uploaded
            // to Cloud Whisper: the user picked offline, and the old code uploaded anyway whenever the
            // local pass returned nothing. Only the Native recogniser - whose file feeding is known
            // to be weak - keeps the cloud fallback, as documented in PRODUCTION_READINESS.
            val chosenModel = prefs.quickNoteAsrModel
            val cloudModel = com.jstar.g1companion.note.NoteTranscriber.MODEL_CLOUD_WHISPER
            val nativeModel = "Native (Android)"
            val isOfflineBundle = chosenModel != cloudModel && chosenModel != nativeModel
            try {
                var text = noteTranscriber.transcribe(
                    note.file,
                    language = prefs.quickNoteLanguage,
                    model = chosenModel
                )
                if (text.isNullOrBlank() && !isOfflineBundle && apiKey.isNotBlank() && chosenModel != cloudModel) {
                    text = noteTranscriber.transcribe(
                        note.file,
                        language = prefs.quickNoteLanguage,
                        model = cloudModel
                    )
                }
                if (!text.isNullOrBlank()) {
                    transcriptsStore.put(key, text)
                    _transcripts.value = transcriptsStore.all()
                }
            } finally {
                // A thrown transcribe used to leave the key in _transcribing forever, so the note
                // could never be retried.
                _transcribing.value = _transcribing.value - key
            }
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
        // The live note engine owns a recognizer (up to ~150 MB for an offline bundle). It was never
        // released here, so every visit to the notes screen leaked one.
        liveNoteCollectJob?.cancel()
        liveNoteCollectJob = null
        liveNoteEngine?.let { engine ->
            runCatching { engine.commitAudio() }
            runCatching { engine.stop() }
            runCatching { engine.release() }
        }
        liveNoteEngine = null
        micLoopbackController.release()
    }
}

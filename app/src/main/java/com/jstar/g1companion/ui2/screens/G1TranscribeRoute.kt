package com.jstar.g1companion.ui2.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.BackHandler
import com.jstar.g1companion.ui2.data.TranscriptionNote
import com.jstar.g1companion.ui2.data.TranscriptionNoteStore
import com.jstar.g1companion.viewmodel.LiveTranscriptionViewModel
import kotlinx.coroutines.delay

/**
 * Binds the reference-styled Transcribe screen to the live transcription pipeline and persists each
 * finished session as a local note.
 *
 * Important lifecycle detail: stopping a glasses-mic session clears the live phrases inside the
 * view model. The session text must therefore be captured and saved *before* calling stop, otherwise
 * the user sees an empty history even though speech was transcribed.
 */
@Composable
fun G1TranscribeRoute(
    transcription: LiveTranscriptionViewModel,
    onBack: () -> Unit,
    onOpenSettings: (() -> Unit)? = null,
    micLabel: String = "",
    onOpenMic: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val store = remember { TranscriptionNoteStore(context) }
    var notes by remember { mutableStateOf(store.all()) }
    var selectedNoteId by remember { mutableStateOf<Long?>(null) }

    val isListening by transcription.liveTranscriptionController.isListening.collectAsState()
    val errorMessage by transcription.errorMessage.collectAsState()
    val whisperError by transcription.whisperError.collectAsState()
    val phrases by transcription.transcribedPhrases.collectAsState()
    val partialTranscript by transcription.partialTranscript.collectAsState()

    var sessionStart by remember { mutableLongStateOf(0L) }
    var elapsedSeconds by remember { mutableLongStateOf(0L) }
    var wasListening by remember { mutableStateOf(false) }
    var sessionText by remember { mutableStateOf("") }
    var sessionSaved by remember { mutableStateOf(false) }

    fun currentText(): String = mergeLiveTranscript(
        lines = phrases.map { it.originalText },
        partialTranscript = partialTranscript
    )

    fun persistSession(text: String) {
        if (sessionSaved) return
        val clean = text.trim()
        if (clean.isEmpty() || sessionStart <= 0L) return
        store.save(
            TranscriptionNote(
                id = System.currentTimeMillis(),
                startedAtMillis = sessionStart,
                durationSeconds = elapsedSeconds.coerceAtLeast(1L),
                text = clean
            )
        )
        notes = store.all()
        sessionSaved = true
    }

    val selectedNote = selectedNoteId?.let { id -> notes.firstOrNull { it.id == id } }
    if (selectedNote != null) {
        BackHandler { selectedNoteId = null }
        G1TranscribeDetailScreen(note = selectedNote, onBack = { selectedNoteId = null })
        return
    }

    // System back must persist the live session and return to Home, not kill the activity while
    // the service is still running.
    BackHandler(enabled = isListening) {
        val latest = currentText()
        sessionText = latest
        persistSession(latest)
        transcription.stopLiveTranscription()
        onBack()
    }

    // Keep a copy of the latest live text while listening. This survives the view-model clear that
    // happens when a glasses session stops.
    LaunchedEffect(isListening, phrases, partialTranscript) {
        if (isListening) sessionText = currentText()
    }

    // Tick the active session so its duration and text can be saved on stop.
    LaunchedEffect(isListening) {
        if (isListening) {
            if (sessionStart == 0L) sessionStart = System.currentTimeMillis()
            sessionSaved = false
            while (isListening) {
                elapsedSeconds = (System.currentTimeMillis() - sessionStart) / 1000L
                delay(1_000)
            }
        }
    }

    LaunchedEffect(isListening) {
        if (!isListening && wasListening) {
            persistSession(sessionText)
            sessionStart = 0L
            elapsedSeconds = 0L
            sessionText = ""
        }
        wasListening = isListening
    }

    DisposableEffect(Unit) { onDispose { notes = store.all() } }

    G1TranscribeScreen(
        notes = notes,
        liveLines = phrases.map { it.originalText },
        partialTranscript = partialTranscript,
        isListening = isListening,
        isStarting = false,
        errorMessage = errorMessage ?: whisperError,
        onEngage = {
            sessionStart = System.currentTimeMillis()
            elapsedSeconds = 0L
            sessionSaved = false
            sessionText = ""
            transcription.startLiveTranscription()
        },
        onStop = {
            // Capture before stop: the glasses-mic path clears phrases synchronously.
            val latest = currentText()
            sessionText = latest
            persistSession(latest)
            transcription.stopLiveTranscription()
        },
        onClear = { transcription.clearLiveTranscription() },
        onBack = {
            if (isListening) {
                val latest = currentText()
                sessionText = latest
                persistSession(latest)
                transcription.stopLiveTranscription()
            }
            onBack()
        },
        onOpenNote = { note -> selectedNoteId = note.id },
        onDeleteNote = { note ->
            store.delete(note.id)
            notes = store.all()
        },
        micLabel = micLabel,
        onOpenMic = onOpenMic,
        onOpenSettings = onOpenSettings
    )
}

internal fun mergeLiveTranscript(lines: List<String>, partialTranscript: String): String =
    buildList {
        lines.forEach { line ->
            val clean = line.trim()
            if (clean.isNotEmpty()) add(clean)
        }
        val live = partialTranscript.trim()
        if (live.isNotEmpty() && lastOrNull() != live) {
            add(live)
        }
    }.joinToString("\n")

package com.example.fahrplan.ui2.screens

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
import com.example.fahrplan.ui2.data.TranscriptionNote
import com.example.fahrplan.ui2.data.TranscriptionNoteStore
import com.example.fahrplan.viewmodel.LiveTranscriptionViewModel
import kotlinx.coroutines.delay

/**
 * Binds the reference-styled Transcribe screen to the live transcription pipeline and persists each
 * finished session as a local note, which is what gives the month-grouped list real content.
 */
@Composable
fun G1TranscribeRoute(
    transcription: LiveTranscriptionViewModel,
    onBack: () -> Unit,
    onOpenSettings: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val store = remember { TranscriptionNoteStore(context) }
    var notes by remember { mutableStateOf(store.all()) }

    val isListening by transcription.liveTranscriptionController.isListening.collectAsState()
    val phrases by transcription.transcribedPhrases.collectAsState()

    var sessionStart by remember { mutableLongStateOf(0L) }
    var elapsedSeconds by remember { mutableLongStateOf(0L) }
    var wasListening by remember { mutableStateOf(false) }

    // Tick the active session so its duration and text can be saved on stop.
    LaunchedEffect(isListening) {
        if (isListening) {
            if (sessionStart == 0L) sessionStart = System.currentTimeMillis()
            while (isListening) {
                elapsedSeconds = (System.currentTimeMillis() - sessionStart) / 1000L
                delay(1_000)
            }
        }
    }

    LaunchedEffect(isListening) {
        if (!isListening && wasListening) {
            val text = phrases.joinToString(" ") { it.originalText }.trim()
            if (text.isNotEmpty() && sessionStart > 0L) {
                store.save(
                    TranscriptionNote(
                        id = System.currentTimeMillis(),
                        startedAtMillis = sessionStart,
                        durationSeconds = elapsedSeconds.coerceAtLeast(1L),
                        text = text
                    )
                )
                notes = store.all()
            }
            sessionStart = 0L
            elapsedSeconds = 0L
        }
        wasListening = isListening
    }

    DisposableEffect(Unit) { onDispose { notes = store.all() } }

    G1TranscribeScreen(
        notes = notes,
        liveLines = phrases.map { it.originalText },
        isListening = isListening,
        isStarting = false,
        onEngage = { transcription.startLiveTranscription() },
        onStop = { transcription.stopLiveTranscription() },
        onClear = { transcription.clearLiveTranscription() },
        onBack = onBack,
        onOpenSettings = onOpenSettings
    )
}

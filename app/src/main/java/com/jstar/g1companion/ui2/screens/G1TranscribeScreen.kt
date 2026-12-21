package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import com.jstar.g1companion.ui2.components.g1Pressable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.jstar.g1companion.ui2.components.G1ClearAction
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1MicPill
import com.jstar.g1companion.ui2.components.G1Motion
import com.jstar.g1companion.ui2.components.G1MotionView
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.data.NoteFormat
import com.jstar.g1companion.ui2.data.TranscriptionNote
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * Transcribe, rebuilt against `docs/ui-reference/07-transcribe.png`.
 *
 * Saved sessions are grouped by month with a 3-line row (title \u00B7 time \u00B7 date + duration); while a
 * session is running the live transcript replaces the list and the action becomes `Stop`.
 */
@Composable
fun G1TranscribeScreen(
    notes: List<TranscriptionNote>,
    liveLines: List<String>,
    partialTranscript: String = "",
    isListening: Boolean,
    isStarting: Boolean,
    onEngage: () -> Unit,
    onStop: () -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
    onOpenNote: (TranscriptionNote) -> Unit = {},
    onDeleteNote: (TranscriptionNote) -> Unit = {},
    micLabel: String = "",
    onOpenMic: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    errorMessage: String? = null
) {
    val groups = NoteFormat.groupByMonth(notes)
    val scrollState = rememberScrollState()

    LaunchedEffect(isListening, liveLines.size, partialTranscript) {
        if (isListening && (liveLines.isNotEmpty() || partialTranscript.isNotBlank())) {
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    G1Theme {
        G1Scaffold(
            title = "Transcribe",
            onBack = onBack,
            actionIcon = "icon_settings",
            onAction = onOpenSettings
        ) { modifier ->
            Column(modifier = modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(scrollState)
                ) {
                    if (micLabel.isNotBlank()) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            G1MicPill(label = "Mic \u00b7 $micLabel", onClick = onOpenMic)
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    // Same red banner style as Translate / Companion AI. Without this the failing
                    // start (e.g. an offline model that is not installed) was completely silent.
                    if (!errorMessage.isNullOrBlank()) {
                        Text(
                            text = errorMessage,
                            style = G1Type.RowValue,
                            color = G1Colors.Alert,
                            modifier = Modifier
                                .fillMaxWidth()
                                .g1Pressable { onOpenSettings?.invoke() }
                                .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    if (isListening) {
                        G1SectionHeader("Live")
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (liveLines.isEmpty() && partialTranscript.isBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    G1MotionView(
                                        motion = G1Motion.Listening,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Text(
                                        text = "Listening\u2026",
                                        style = G1Type.RowLabel,
                                        color = G1Colors.TextSecondary
                                    )
                                }
                            } else {
                                liveLines.takeLast(12).forEach { line ->
                                    Text(text = line, style = G1Type.RowLabel, color = G1Colors.TextPrimary)
                                }
                                if (partialTranscript.isNotBlank()) {
                                    Text(
                                        text = partialTranscript,
                                        style = G1Type.RowValue.copy(fontStyle = FontStyle.Italic),
                                        color = G1Colors.TextDim
                                    )
                                }
                            }
                        }
                    } else if (groups.isEmpty()) {
                        G1SectionHeader("Notes")
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                                .padding(20.dp)
                        ) {
                            Text(
                                text = "No notes yet. Engage to capture a session.",
                                style = G1Type.RowLabel,
                                color = G1Colors.TextSecondary
                            )
                        }
                    } else {
                        groups.forEach { (monthKey, monthNotes) ->
                            G1SectionHeader(NoteFormat.monthLabel(monthNotes.first().startedAtMillis))
                            Column(verticalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)) {
                                monthNotes.forEach { note ->
                                    NoteRow(
                                        note = note,
                                        onClick = { onOpenNote(note) },
                                        onDelete = { onDeleteNote(note) }
                                    )
                                }
                            }
                        }
                    }
                    if (notes.isNotEmpty() && !isListening) {
                        Text(
                            text = "${notes.size} Records",
                            style = G1Type.RowValue,
                            color = G1Colors.TextSecondary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 20.dp),
                            textAlign = TextAlign.Center
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                }

                Column(modifier = Modifier.padding(top = 12.dp, bottom = 24.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        G1PrimaryAction(
                            label = when {
                                isStarting -> "Starting\u2026"
                                isListening -> "Stop"
                                else -> "Engage"
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !isStarting,
                            onClick = { if (isListening) onStop() else onEngage() }
                        )
                        G1ClearAction(onClick = onClear)
                    }
                }
            }
        }
    }
}

@Composable
private fun NoteRow(
    note: TranscriptionNote,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    var armed by remember(note.id) { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            delay(3_000)
            armed = false
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 96.dp)
            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
            .clickable(onClick = onClick)
            .padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = "Note", style = G1Type.RowLabel, color = G1Colors.TextPrimary)
            Spacer(Modifier.height(4.dp))
            // Reference meta line: "15:32  05/12/2026 \u00B7 12 sec"
            Text(
                text = "${NoteFormat.clock(note.startedAtMillis)}  " +
                    "${NoteFormat.date(note.startedAtMillis)} \u00B7 " +
                    NoteFormat.duration(note.durationSeconds),
                style = G1Type.RowValue,
                color = G1Colors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            modifier = Modifier
                .size(40.dp)
                .g1Pressable {
                    if (armed) {
                        armed = false
                        onDelete()
                    } else {
                        armed = true
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            G1Icon(
                name = if (armed) "icon_delete_red" else "icon_delete",
                modifier = Modifier.size(18.dp),
                tint = if (armed) G1Colors.Alert else G1Colors.TextDim
            )
        }
        G1Icon(
            name = "icon_s_arrow_right",
            modifier = Modifier
                .padding(start = 4.dp)
                .size(G1Dimens.Chevron),
            tint = G1Colors.TextSecondary
        )
    }
}

/** Full saved transcript, separate from the live/list view so the saved text is what is reviewed. */
@Composable
fun G1TranscribeDetailScreen(
    note: TranscriptionNote,
    onBack: () -> Unit
) {
    G1Theme {
        G1Scaffold(title = "Transcript", onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                Text(
                    text = "${NoteFormat.clock(note.startedAtMillis)}  " +
                        "${NoteFormat.date(note.startedAtMillis)} \u00B7 " +
                        NoteFormat.duration(note.durationSeconds),
                    style = G1Type.RowValue,
                    color = G1Colors.TextSecondary
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = note.text,
                    style = G1Type.RowLabel,
                    color = G1Colors.TextPrimary
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

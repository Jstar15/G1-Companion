package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1Motion
import com.jstar.g1companion.ui2.components.G1MotionView
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type
import kotlinx.coroutines.delay
import java.util.Locale

/** One saved voice note, decoupled from the storage model. */
data class G1NoteRow(
    val id: Long,
    val name: String,
    val duration: String,
    val timestampMillis: Long = 0L
)

/** `00:22 - 12 Dec 18:02` subtitle; the date is omitted when unknown. */
fun noteSubtitle(row: G1NoteRow): String {
    if (row.timestampMillis <= 0L) return row.duration
    val when_ = java.time.Instant.ofEpochMilli(row.timestampMillis)
        .atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.UK))
    return "${row.duration} - $when_"
}

/** `0:07` elapsed label for the recording card. */
fun recordingClock(seconds: Long): String =
    String.format(Locale.UK, "%d:%02d", seconds / 60, seconds % 60)

/**
 * Quick Note, matching the original's gesture-first behaviour: hold the right TouchBar to record,
 * release to stop. The same recording can be started from the header action when the glasses are
 * connected, and every note can be played back or deleted here.
 */
@Composable
fun G1QuickNoteScreen(
    isConnected: Boolean,
    isRecording: Boolean,
    notes: List<G1NoteRow>,
    playingId: Long?,
    onRecord: () -> Unit,
    onStopRecording: () -> Unit,
    onOpen: (G1NoteRow) -> Unit,
    onPlay: (G1NoteRow) -> Unit,
    onStopPlayback: () -> Unit,
    onDelete: (G1NoteRow) -> Unit,
    onOpenSettings: () -> Unit,
    errorMessage: String? = null,
    onBack: () -> Unit
) {
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(isRecording) {
        if (isRecording) {
            elapsed = 0L
            while (isRecording) {
                delay(1_000)
                elapsed += 1
            }
        }
    }

    G1Theme {
        G1Scaffold(
            title = "Quick Note",
            onBack = onBack,
            actionIcon = "icon_settings",
            actionDescription = "Quick Note settings",
            onAction = onOpenSettings
        ) { modifier ->
            Column(modifier = modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                ) {
                    Spacer(Modifier.height(G1Dimens.GroupGap))

                    // Blocking problems (e.g. the selected offline ASR model is not installed) use
                    // the same red banner as Translate / Companion AI instead of failing silently.
                    if (!errorMessage.isNullOrBlank()) {
                        Text(
                            text = errorMessage,
                            style = G1Type.RowValue,
                            color = G1Colors.Alert,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                    }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        .padding(horizontal = 20.dp, vertical = 18.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (isRecording) {
                            G1MotionView(G1Motion.Listening, Modifier.size(32.dp))
                        } else {
                            G1Icon(
                                name = "icon_quick_note",
                                modifier = Modifier.size(24.dp),
                                tint = G1Colors.TextSecondary
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isRecording) "Recording ${recordingClock(elapsed)}" else "Hold right TouchBar to record",
                                style = G1Type.RowLabel,
                                color = if (isRecording) G1Colors.TextPrimary else G1Colors.TextSecondary
                            )
                            Text(
                                text = if (isConnected) {
                                    "Release to stop and save"
                                } else {
                                    "Connect the glasses to record a note"
                                },
                                style = G1Type.RowValue,
                                color = G1Colors.TextSecondary
                            )
                        }
                    }
                }

                G1SectionHeader("Notes  ${notes.size}")
                if (notes.isEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                            .padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        G1Icon(
                            name = "icon_quick_note",
                            modifier = Modifier.size(22.dp),
                            tint = G1Colors.TextDim
                        )
                        Column {
                            Text(
                                text = "No notes yet",
                                style = G1Type.RowLabel,
                                color = G1Colors.TextSecondary
                            )
                            Text(
                                text = "Hold the right TouchBar to record one",
                                style = G1Type.RowValue,
                                color = G1Colors.TextDim
                            )
                        }
                    }
                } else {
                    G1Group {
                        notes.forEachIndexed { index, note ->
                            if (index > 0) G1GroupDivider(indent = false)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = G1Dimens.RowHeight)
                                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .background(G1Colors.SurfaceAlt, RoundedCornerShape(10.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    G1Icon(
                                        name = "icon_quick_note",
                                        modifier = Modifier.size(18.dp),
                                        tint = G1Colors.TextSecondary
                                    )
                                }
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .g1Pressable { onOpen(note) }
                                ) {
                                    Text(
                                        text = note.name,
                                        style = G1Type.RowLabel,
                                        color = G1Colors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = noteSubtitle(note),
                                        style = G1Type.RowValue,
                                        color = G1Colors.TextSecondary
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .g1Pressable {
                                            if (playingId == note.id) onStopPlayback() else onPlay(note)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    G1Icon(
                                        name = if (playingId == note.id) "icon_pause" else "icon_play",
                                        modifier = Modifier.size(20.dp),
                                        tint = if (playingId == note.id) {
                                            G1Colors.Alert
                                        } else {
                                            G1Colors.Accent
                                        }
                                    )
                                }
                                // Deleting a note is irreversible and this icon sits next to the play
                                // button, so the first tap arms it (the icon turns into a red "!")
                                // and the second one deletes.
                                var armed by androidx.compose.runtime.remember(note.id) {
                                    androidx.compose.runtime.mutableStateOf(false)
                                }
                                androidx.compose.runtime.LaunchedEffect(armed) {
                                    if (armed) {
                                        kotlinx.coroutines.delay(4_000)
                                        armed = false
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .g1Pressable {
                                            if (armed) {
                                                armed = false
                                                onDelete(note)
                                            } else {
                                                armed = true
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    G1Icon(
                                        // Armed state reuses the reference app's red delete glyph:
                                        // there is no dedicated alert asset in the recovered set.
                                        name = if (armed) "icon_delete_red" else "icon_delete",
                                        modifier = Modifier.size(18.dp),
                                        tint = if (armed) G1Colors.Alert else G1Colors.TextDim
                                    )
                                }
                            }
                        }
                    }
                }

                G1HelperText(
                    "Notes are recorded on the phone" +
                        if (isConnected) " or through the glasses microphone, whichever source is selected." else "."
                )
                Spacer(Modifier.height(16.dp))
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    G1PrimaryAction(
                        label = if (isRecording) "Stop & save" else "Record note",
                        enabled = true,
                        onClick = { if (isRecording) onStopRecording() else onRecord() }
                    )
                }
            }
        }
    }
}

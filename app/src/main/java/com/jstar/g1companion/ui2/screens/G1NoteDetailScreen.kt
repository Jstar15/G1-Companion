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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1Icon
import androidx.compose.foundation.layout.size
import com.jstar.g1companion.ui2.components.G1Motion
import com.jstar.g1companion.ui2.components.G1MotionView
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type
import java.util.Locale

/** `0:07` style playback clock. */
fun playbackClock(millis: Int): String {
    val safe = millis.coerceAtLeast(0)
    val totalSeconds = safe / 1000
    return String.format(Locale.UK, "%d:%02d", totalSeconds / 60, totalSeconds % 60)
}

/**
 * One saved note in detail: playback with position, rename and delete (with confirmation).
 * Mirrors the original's `quick_note_detail_edit` screen at the level our local storage supports.
 */
@Composable
fun G1NoteDetailScreen(
    name: String,
    subtitle: String,
    durationMs: Int,
    isPlaying: Boolean,
    positionMs: Int,
    onPlay: () -> Unit,
    onStop: () -> Unit,
    onSeek: (Int) -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
    transcript: String? = null,
    isTranscribing: Boolean = false,
    canDisplay: Boolean = false,
    onShowOnGlasses: (() -> Unit)? = null,
    onTranscribe: (() -> Unit)? = null
) {
    var showRename by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var draftName by remember(name) { mutableStateOf(name) }

    G1Theme {
        G1Scaffold(
            title = "Note",
            onBack = onBack,
            actions = {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .g1Pressable { showRename = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "Rename note",
                        tint = G1Colors.TextPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        ) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(Modifier.height(G1Dimens.GroupGap))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        .padding(horizontal = 20.dp, vertical = 18.dp)
                ) {
                    Text(text = name, style = G1Type.RowLabel, color = G1Colors.TextPrimary)
                    Spacer(Modifier.height(4.dp))
                    Text(text = subtitle, style = G1Type.RowValue, color = G1Colors.TextSecondary)
                    Spacer(Modifier.height(16.dp))
                    LinearProgressIndicator(
                        progress = {
                            if (durationMs <= 0) 0f
                            else (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp),
                        color = G1Colors.TextPrimary,
                        trackColor = G1Colors.Divider
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = playbackClock(if (isPlaying) positionMs else 0),
                            style = G1Type.RowValue,
                            color = G1Colors.TextSecondary
                        )
                        Text(
                            text = playbackClock(durationMs),
                            style = G1Type.RowValue,
                            color = G1Colors.TextSecondary
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .background(G1Colors.SurfaceAlt, CircleShape)
                                .g1Pressable { if (isPlaying) onStop() else onPlay() },
                            contentAlignment = Alignment.Center
                        ) {
                            G1Icon(
                                name = if (isPlaying) "icon_pause" else "icon_play",
                                modifier = Modifier.size(22.dp),
                                tint = if (isPlaying) G1Colors.Alert else G1Colors.Accent
                            )
                        }
                    }
                }

                G1SectionHeader("Transcript")
                G1Group {
                    Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                        when {
                            transcript != null && transcript.isNotBlank() -> Text(
                                text = transcript,
                                style = G1Type.RowValue,
                                color = G1Colors.TextPrimary
                            )
                            isTranscribing -> Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                G1MotionView(G1Motion.Listening, Modifier.size(20.dp))
                                Text(
                                    text = "Transcribing\u2026",
                                    style = G1Type.RowValue,
                                    color = G1Colors.TextSecondary
                                )
                            }
                            else -> Text(
                                text = "No transcript yet.",
                                style = G1Type.RowValue,
                                color = G1Colors.TextSecondary
                            )
                        }
                    }
                    if (onTranscribe != null && transcript.isNullOrBlank() && !isTranscribing) {
                        G1GroupDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(G1Dimens.RowHeight)
                                .g1Pressable(onClick = onTranscribe)
                                .padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Transcribe note",
                                style = G1Type.RowLabel,
                                color = G1Colors.TextPrimary
                            )
                            Text(text = "Start", style = G1Type.RowValue, color = G1Colors.Accent)
                        }
                    }
                    if (onShowOnGlasses != null) {
                        G1GroupDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(G1Dimens.RowHeight)
                                .g1Pressable(
                                    enabled = transcript != null && transcript.isNotBlank() && canDisplay,
                                    onClick = onShowOnGlasses
                                )
                                .padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Show on glasses",
                                style = G1Type.RowLabel,
                                color = if (transcript != null && canDisplay) {
                                    G1Colors.TextPrimary
                                } else {
                                    G1Colors.TextDim
                                }
                            )
                            Text(
                                text = if (canDisplay) "Send" else "Connect",
                                style = G1Type.RowValue,
                                color = if (transcript != null && canDisplay) {
                                    G1Colors.Accent
                                } else {
                                    G1Colors.TextDim
                                }
                            )
                        }
                    }
                }

                G1SectionHeader("Edit")
                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .g1Pressable { showRename = true }
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = "Rename note", style = G1Type.RowLabel, color = G1Colors.TextPrimary)
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Edit",
                            tint = G1Colors.Accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    G1GroupDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .g1Pressable { showDelete = true }
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = "Delete note", style = G1Type.RowLabel, color = G1Colors.Alert)
                        G1Icon(
                            name = "icon_delete_red",
                            modifier = Modifier.size(20.dp),
                            tint = G1Colors.Alert
                        )
                    }
                }
                G1HelperText("Notes live on this phone only. Nothing is uploaded.")
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showRename) {
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text("Rename note", style = G1Type.RowLabel) },
            text = {
                OutlinedTextField(
                    value = draftName,
                    onValueChange = { draftName = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRename = false
                        val trimmed = draftName.trim()
                        if (trimmed.isNotEmpty() && trimmed != name) onRename(trimmed)
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showRename = false }) { Text("Cancel") }
            }
        )
    }

    if (showDelete) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text("Delete note?", style = G1Type.RowLabel) },
            text = { Text("This removes the recording from this phone.", style = G1Type.RowValue) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDelete = false
                        onDelete()
                    }
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { showDelete = false }) { Text("Cancel") }
            }
        )
    }
}

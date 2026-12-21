package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import kotlinx.coroutines.delay
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.data.TelepromptScript
import com.jstar.g1companion.ui2.data.TelepromptSort
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Teleprompt Files list, matching the official Even Realities G1 app (`01_current.png` & `02_menu.png`):
 * - Top bar: `<` back, `Teleprompt`, `...` menu button
 * - `...` dropdown sheet: Auto-Resume to Last Position toggle, Multiple Selection, Sort (Last Modified / Created Time)
 * - `Files  N` section header + dark script cards with title, `MM/dd/yyyy HH:mm` date, and `>` chevron
 * - Bottom two equal buttons: `New` and `Import` (or `Delete (N)` in multiple-selection mode)
 */
@Composable
fun G1TelepromptScreen(
    scripts: List<TelepromptScript>,
    autoResume: Boolean = true,
    sortBy: TelepromptSort = TelepromptSort.LAST_MODIFIED,
    onToggleAutoResume: (Boolean) -> Unit = {},
    onChangeSort: (TelepromptSort) -> Unit = {},
    onOpen: (TelepromptScript) -> Unit,
    onNew: () -> Unit,
    onImport: () -> Unit,
    onDeleteSelected: (Set<Long>) -> Unit,
    onBack: () -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    var multiSelect by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<Long>()) }

    val dateFormatter = remember { SimpleDateFormat("M/d/yyyy HH:mm", Locale.US) }

    G1Theme {
        Box(modifier = Modifier.fillMaxSize()) {
            G1Scaffold(
                title = if (multiSelect) "Select Files" else "Teleprompt",
                onBack = {
                    if (multiSelect) {
                        multiSelect = false
                        selectedIds = emptySet()
                    } else {
                        onBack()
                    }
                },
                actionIcon = if (multiSelect) "icon_close" else "icon_more",
                onAction = {
                    if (multiSelect) {
                        multiSelect = false
                        selectedIds = emptySet()
                    } else {
                        showMenu = true
                    }
                }
            ) { modifier ->
                Column(modifier = modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = G1Dimens.SectionGap, bottom = 12.dp, start = 4.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Files",
                                style = G1Type.SectionHeader,
                                color = G1Colors.TextSecondary,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${scripts.size}",
                                style = G1Type.SectionHeader,
                                color = G1Colors.TextSecondary
                            )
                        }

                        if (scripts.isEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                                    .padding(20.dp)
                            ) {
                                Text(
                                    text = "No scripts yet.",
                                    style = G1Type.RowLabel,
                                    color = G1Colors.TextPrimary
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Write one with New, or import a .txt file.",
                                    style = G1Type.RowValue,
                                    color = G1Colors.TextSecondary
                                )
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)) {
                                scripts.forEach { script ->
                                    val isSelected = script.id in selectedIds
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 84.dp)
                                            .background(
                                                if (isSelected) G1Colors.SelectedSegment else G1Colors.Surface,
                                                RoundedCornerShape(G1Dimens.CardRadius)
                                            )
                                            .g1Pressable {
                                                if (multiSelect) {
                                                    selectedIds = if (isSelected) {
                                                        selectedIds - script.id
                                                    } else {
                                                        selectedIds + script.id
                                                    }
                                                } else {
                                                    onOpen(script)
                                                }
                                            }
                                            .padding(horizontal = 20.dp, vertical = 16.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (multiSelect) {
                                            G1Icon(
                                                name = if (isSelected) "icon_checkbox_yellow_dark" else "icon_checkbox",
                                                modifier = Modifier.size(22.dp),
                                                tint = if (isSelected) G1Colors.Highlight else G1Colors.TextSecondary
                                            )
                                            Spacer(Modifier.width(14.dp))
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = script.title,
                                                style = G1Type.RowLabel,
                                                color = G1Colors.TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(Modifier.height(6.dp))
                                            val ts = if (sortBy == TelepromptSort.CREATED_TIME) {
                                                script.createdAtMillis
                                            } else {
                                                script.updatedAtMillis
                                            }
                                            Text(
                                                text = dateFormatter.format(Date(ts)),
                                                style = G1Type.RowValue,
                                                color = G1Colors.TextSecondary
                                            )
                                        }
                                        if (!multiSelect) {
                                            // Same two-tap delete as the Transcribe list: first tap
                                            // arms (red), second tap deletes; disarms after 3 s.
                                            TelepromptRowDelete(
                                                scriptId = script.id,
                                                onDelete = { onDeleteSelected(setOf(script.id)) }
                                            )
                                            G1Icon(
                                                name = "icon_s_arrow_right",
                                                modifier = Modifier
                                                    .padding(start = 8.dp)
                                                    .size(G1Dimens.Chevron),
                                                tint = G1Colors.TextSecondary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                    }

                    if (multiSelect) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)
                        ) {
                            TelepromptAction(
                                label = "Cancel",
                                icon = "icon_close",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    multiSelect = false
                                    selectedIds = emptySet()
                                }
                            )
                            TelepromptAction(
                                label = if (selectedIds.isEmpty()) "Delete" else "Delete (${selectedIds.size})",
                                icon = if (selectedIds.isNotEmpty()) "icon_delete_red" else "icon_delete",
                                tint = if (selectedIds.isNotEmpty()) G1Colors.Alert else G1Colors.TextDim,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (selectedIds.isNotEmpty()) {
                                        onDeleteSelected(selectedIds)
                                        selectedIds = emptySet()
                                        multiSelect = false
                                    }
                                }
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)
                        ) {
                            TelepromptAction(
                                label = "New",
                                icon = "icon_add",
                                modifier = Modifier.weight(1f),
                                onClick = onNew
                            )
                            TelepromptAction(
                                label = "Import",
                                icon = "icon_import",
                                modifier = Modifier.weight(1f),
                                onClick = onImport
                            )
                        }
                    }
                }
            }

            if (showMenu) {
                TelepromptFilesMenuOverlay(
                    autoResume = autoResume,
                    sortBy = sortBy,
                    onToggleAutoResume = onToggleAutoResume,
                    onEnterMultiSelect = {
                        showMenu = false
                        multiSelect = true
                        selectedIds = emptySet()
                    },
                    onSelectSort = {
                        onChangeSort(it)
                        showMenu = false
                    },
                    onDismiss = { showMenu = false }
                )
            }
        }
    }
}

@Composable
private fun TelepromptRowDelete(scriptId: Long, onDelete: () -> Unit) {
    var armed by remember(scriptId) { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            delay(3_000)
            armed = false
        }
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
}

/** Top dropdown Settings sheet matching `02_menu.png` from the official Even Realities app. */
@Composable
private fun TelepromptFilesMenuOverlay(
    autoResume: Boolean,
    sortBy: TelepromptSort,
    onToggleAutoResume: (Boolean) -> Unit,
    onEnterMultiSelect: () -> Unit,
    onSelectSort: (TelepromptSort) -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.65f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    G1Colors.Surface,
                    RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Box(modifier = Modifier.fillMaxWidth().height(44.dp)) {
                Text(
                    text = "Settings",
                    style = G1Type.PageTitle,
                    color = G1Colors.TextPrimary,
                    modifier = Modifier.align(Alignment.Center)
                )
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .align(Alignment.CenterEnd)
                        .g1Pressable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    G1Icon("icon_close", Modifier.size(20.dp), G1Colors.TextPrimary)
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(text = "Operation", style = G1Type.SectionHeader, color = G1Colors.TextSecondary)
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp)
                    .g1Pressable { onToggleAutoResume(!autoResume) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                G1Icon("icon_play", Modifier.size(22.dp), G1Colors.TextPrimary)
                Spacer(Modifier.width(14.dp))
                Text(
                    text = "Auto-Resume to Last Position",
                    style = G1Type.RowLabel,
                    color = G1Colors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = autoResume,
                    onCheckedChange = onToggleAutoResume,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = G1Colors.Highlight,
                        checkedTrackColor = G1Colors.SelectedSegment,
                        uncheckedThumbColor = G1Colors.TextSecondary,
                        uncheckedTrackColor = G1Colors.SurfaceAlt
                    )
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp)
                    .g1Pressable(onClick = onEnterMultiSelect),
                verticalAlignment = Alignment.CenterVertically
            ) {
                G1Icon("icon_checklist", Modifier.size(22.dp), G1Colors.TextPrimary)
                Spacer(Modifier.width(14.dp))
                Text(
                    text = "Multiple Selection",
                    style = G1Type.RowLabel,
                    color = G1Colors.TextPrimary
                )
            }

            Spacer(Modifier.height(16.dp))
            Text(text = "Sort", style = G1Type.SectionHeader, color = G1Colors.TextSecondary)
            Spacer(Modifier.height(12.dp))

            TelepromptSort.entries.forEach { option ->
                val selected = sortBy == option
                val accent = if (selected) G1Colors.Highlight else G1Colors.TextPrimary
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .g1Pressable { onSelectSort(option) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    G1Icon(
                        name = if (option == TelepromptSort.LAST_MODIFIED) "icon_reset" else "icon_add",
                        modifier = Modifier.size(22.dp),
                        tint = accent
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        text = option.label,
                        style = G1Type.RowLabel,
                        color = accent,
                        modifier = Modifier.weight(1f)
                    )
                    if (selected) {
                        G1Icon(
                            name = "icon_checkmark_yellow_dark",
                            modifier = Modifier.size(18.dp),
                            tint = G1Colors.Highlight
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun TelepromptAction(
    label: String,
    icon: String,
    tint: Color = G1Colors.TextPrimary,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(54.dp)
            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.ButtonRadius))
            .g1Pressable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            G1Icon(name = icon, modifier = Modifier.size(20.dp), tint = tint)
            Text(text = label, style = G1Type.RowLabel, color = tint)
        }
    }
}

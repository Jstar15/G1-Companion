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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.data.NoteFormat
import com.jstar.g1companion.ui2.data.TelepromptScript
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * Teleprompt list, matching the reference: header menu, a `Files N` header row, script cards with
 * their save date, and the two bottom actions (New / Import).
 */
@Composable
fun G1TelepromptScreen(
    scripts: List<TelepromptScript>,
    onOpen: (TelepromptScript) -> Unit,
    onNew: () -> Unit,
    onImport: () -> Unit,
    onDelete: (TelepromptScript) -> Unit,
    onSettings: () -> Unit,
    onBack: () -> Unit
) {
    G1Theme {
        G1Scaffold(
            title = "Teleprompt",
            onBack = onBack,
            actionIcon = "icon_more",
            onAction = onSettings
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
                            .padding(top = G1Dimens.SectionGap, bottom = 10.dp, start = 4.dp),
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
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 76.dp)
                                        .background(
                                            G1Colors.Surface,
                                            RoundedCornerShape(G1Dimens.CardRadius)
                                        )
                                        .g1Pressable { onOpen(script) }
                                        .padding(horizontal = 20.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = script.title,
                                            style = G1Type.RowLabel,
                                            color = G1Colors.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = NoteFormat.date(script.updatedAtMillis),
                                            style = G1Type.RowValue,
                                            color = G1Colors.TextSecondary
                                        )
                                    }
                                    G1Icon(
                                        name = "icon_s_arrow_right",
                                        modifier = Modifier
                                            .padding(start = 12.dp)
                                            .size(G1Dimens.Chevron),
                                        tint = G1Colors.TextSecondary
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }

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
}

@Composable
private fun TelepromptAction(
    label: String,
    icon: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(52.dp)
            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.ButtonRadius))
            .g1Pressable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            G1Icon(name = icon, modifier = Modifier.size(20.dp), tint = G1Colors.TextPrimary)
            Text(text = label, style = G1Type.RowLabel, color = G1Colors.TextPrimary)
        }
    }
}

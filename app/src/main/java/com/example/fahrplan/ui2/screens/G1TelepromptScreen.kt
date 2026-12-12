package com.example.fahrplan.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import com.example.fahrplan.ui2.components.g1Pressable
import com.example.fahrplan.ui2.components.G1Icon
import com.example.fahrplan.ui2.components.G1Scaffold
import com.example.fahrplan.ui2.components.G1SectionHeader
import com.example.fahrplan.ui2.data.NoteFormat
import com.example.fahrplan.ui2.data.TelepromptScript
import com.example.fahrplan.ui2.data.TelepromptText
import com.example.fahrplan.ui2.theme.G1Colors
import com.example.fahrplan.ui2.theme.G1Dimens
import com.example.fahrplan.ui2.theme.G1Theme
import com.example.fahrplan.ui2.theme.G1Type

/**
 * Teleprompt list, rebuilt against `docs/ui-reference/probe/teleprompt.png`.
 *
 * `Files N` count, `New` / `Import` text actions in the header, and one row per saved script.
 */
@Composable
fun G1TelepromptScreen(
    scripts: List<TelepromptScript>,
    onOpen: (TelepromptScript) -> Unit,
    onNew: () -> Unit,
    onImport: () -> Unit,
    onDelete: (TelepromptScript) -> Unit,
    onBack: () -> Unit
) {
    G1Theme {
        G1Scaffold(
            title = "Teleprompt",
            onBack = onBack,
            actions = {
                Text(
                    text = "New",
                    style = G1Type.RowValue,
                    color = G1Colors.TextPrimary,
                    modifier = Modifier
                        .g1Pressable(onClick = onNew)
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                )
                Text(
                    text = "Import",
                    style = G1Type.RowValue,
                    color = G1Colors.TextPrimary,
                    modifier = Modifier
                        .g1Pressable(onClick = onImport)
                        .padding(start = 4.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)
                )
            }
        ) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                G1SectionHeader("Files  ${scripts.size}")
                if (scripts.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                            .padding(20.dp)
                    ) {
                        Text(
                            text = "No scripts yet. Tap New to write one.",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextSecondary
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)) {
                        scripts.forEach { script ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 72.dp)
                                    .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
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
                                        text = "${TelepromptText.wordCount(script.body)} words \u00B7 ${NoteFormat.date(script.updatedAtMillis)}",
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
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

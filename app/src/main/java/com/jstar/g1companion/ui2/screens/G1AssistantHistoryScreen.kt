package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.data.AssistantConversation
import com.jstar.g1companion.ui2.data.NoteFormat
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * Assistant history, rebuilt against `docs/ui-reference/probe/even_ai.png`.
 *
 * Month-grouped conversation rows whose title is the first user line, plus a `New chat` action in
 * the header. Opening a row or starting a chat goes to the live assistant screen.
 */
@Composable
fun G1AssistantHistoryScreen(
    conversations: List<AssistantConversation>,
    onOpenConversation: (AssistantConversation) -> Unit,
    onDeleteConversation: (AssistantConversation) -> Unit = {},
    onNewChat: () -> Unit,
    onBack: () -> Unit
) {
    val groups = NoteFormat.groupByMonth(
        conversations.map {
            com.jstar.g1companion.ui2.data.TranscriptionNote(
                id = it.id,
                startedAtMillis = it.startedAtMillis,
                durationSeconds = 0L,
                text = it.title
            )
        }
    )
    val byId = conversations.associateBy { it.id }

    G1Theme {
        G1Scaffold(
            title = "Companion AI",
            onBack = onBack,
            actionIcon = "icon_add",
            actionDescription = "New chat",
            onAction = onNewChat
        ) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                if (conversations.isEmpty()) {
                    G1SectionHeader("History")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                            .padding(20.dp)
                    ) {
                        Text(
                            text = "No conversations yet. Start one with +.",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextSecondary
                        )
                    }
                } else {
                    groups.forEach { (_, monthNotes) ->
                        G1SectionHeader(NoteFormat.monthLabel(monthNotes.first().startedAtMillis))
                        Column(verticalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)) {
                            monthNotes.forEach { note ->
                                val conversation = byId[note.id] ?: return@forEach
                                var armed by remember(conversation.id) { mutableStateOf(false) }
                                LaunchedEffect(armed) {
                                    if (armed) {
                                        delay(3_000)
                                        armed = false
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 72.dp)
                                        .background(
                                            G1Colors.Surface,
                                            RoundedCornerShape(G1Dimens.CardRadius)
                                        )
                                        .g1Pressable { onOpenConversation(conversation) }
                                        .padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = conversation.title,
                                            style = G1Type.RowLabel,
                                            color = G1Colors.TextPrimary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = "${NoteFormat.clock(conversation.startedAtMillis)} \u00B7 ${conversation.turns} turns",
                                            style = G1Type.RowValue,
                                            color = G1Colors.TextSecondary
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .g1Pressable {
                                                if (armed) {
                                                    armed = false
                                                    onDeleteConversation(conversation)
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
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

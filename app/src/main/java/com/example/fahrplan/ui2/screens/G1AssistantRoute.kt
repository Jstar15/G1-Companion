package com.example.fahrplan.ui2.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.example.fahrplan.ui2.data.AssistantConversation
import com.example.fahrplan.ui2.data.AssistantHistoryStore
import com.example.fahrplan.ui2.data.ConversationTitles
import com.example.fahrplan.viewmodel.AIAssistantViewModel

/**
 * Binds the reference-styled assistant history to the real AI assistant: each voice session is
 * persisted locally (title = first user line) so the month-grouped list has genuine content.
 */
@Composable
fun G1AssistantRoute(
    aiAssistant: AIAssistantViewModel,
    onOpenChat: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val store = remember { AssistantHistoryStore(context) }
    var conversations by remember { mutableStateOf(store.all()) }

    val messages by aiAssistant.messages.collectAsState()
    val isListening by aiAssistant.liveTranscriptionController.isListening.collectAsState()

    var sessionStart by remember { mutableLongStateOf(0L) }
    var wasListening by remember { mutableStateOf(false) }

    LaunchedEffect(isListening) {
        if (isListening) {
            if (sessionStart == 0L) sessionStart = System.currentTimeMillis()
        } else if (wasListening) {
            val userLines = messages.filter { it.isUser }.map { it.text }.filter { it.isNotBlank() }
            if (userLines.isNotEmpty() && sessionStart > 0L) {
                store.save(
                    AssistantConversation(
                        id = System.currentTimeMillis(),
                        startedAtMillis = sessionStart,
                        title = ConversationTitles.fromFirstUserLine(userLines.first()),
                        turns = messages.size
                    )
                )
                conversations = store.all()
            }
            sessionStart = 0L
        }
        wasListening = isListening
    }

    // Leaving the page mid-session must still keep what was said: save on dispose if the session had
    // content that the stop-transition never captured.
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            val userLines = messages.filter { it.isUser }.map { it.text }.filter { it.isNotBlank() }
            if (userLines.isNotEmpty() && sessionStart > 0L) {
                store.save(
                    AssistantConversation(
                        id = System.currentTimeMillis(),
                        startedAtMillis = sessionStart,
                        title = ConversationTitles.fromFirstUserLine(userLines.first()),
                        turns = messages.size
                    )
                )
                sessionStart = 0L
            }
        }
    }

    G1AssistantHistoryScreen(
        conversations = conversations,
        onOpenConversation = { onOpenChat() },
        onNewChat = { onOpenChat() },
        onBack = onBack
    )
}

package com.jstar.g1companion.ui2.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.jstar.g1companion.viewmodel.AIAssistantViewModel

/**
 * Binds the reference-styled assistant history to the real AI assistant.
 *
 * The rows live in [AIAssistantViewModel] now: this screen is disposed the moment the user opens the
 * chat route, so saving here meant a conversation started (and spoken) from the chat route was never
 * written and never appeared in the list.
 */
@Composable
fun G1AssistantRoute(
    aiAssistant: AIAssistantViewModel,
    onOpenChat: () -> Unit,
    onBack: () -> Unit
) {
    val conversations by aiAssistant.assistantHistory.collectAsState()

    // Re-read on entry so a session saved while the chat route was open shows up immediately.
    LaunchedEffect(Unit) {
        aiAssistant.refreshAssistantHistory()
    }

    G1AssistantHistoryScreen(
        conversations = conversations,
        onOpenConversation = { onOpenChat() },
        onDeleteConversation = { aiAssistant.deleteAssistantHistory(it.id) },
        onNewChat = { onOpenChat() },
        onBack = onBack
    )
}

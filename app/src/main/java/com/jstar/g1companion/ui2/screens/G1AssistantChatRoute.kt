package com.jstar.g1companion.ui2.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.jstar.g1companion.viewmodel.AIAssistantViewModel

/**
 * Binds the reference-styled chat to the live assistant session: transcript, streaming response,
 * status line, and a model picker that writes through to the shared settings.
 */
@Composable
fun G1AssistantChatRoute(
    aiAssistant: AIAssistantViewModel,
    onBack: () -> Unit,
    onOpenApiKeys: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null
) {
    val messages by aiAssistant.messages.collectAsState()
    val streaming by aiAssistant.streamingResponse.collectAsState()
    val status by aiAssistant.statusText.collectAsState()
    val errorMessage by aiAssistant.errorMessage.collectAsState()
    val isListening by aiAssistant.liveTranscriptionController.isListening.collectAsState()
    val selectedModel by aiAssistant.selectedModel.collectAsState()
    val teleprompterSpeed by aiAssistant.teleprompterSpeed.collectAsState()

    var pickingModel by remember { mutableStateOf(false) }

    if (pickingModel) {
        G1SingleSelectScreen(
            title = "Model",
            options = aiAssistant.aiModelOptions,
            selected = selectedModel,
            onSelect = { model ->
                aiAssistant.setModel(model)
                pickingModel = false
            },
            onBack = { pickingModel = false }
        )
        return
    }

    G1AssistantChatScreen(
        lines = messages.map { G1ChatLine(isUser = it.isUser, text = it.text) },
        streamingText = streaming,
        statusText = status,
        isListening = isListening,
        selectedModel = selectedModel,
        errorMessage = errorMessage,
        teleprompterSpeedLabel = aiAssistant.teleprompterSpeedShortLabel(teleprompterSpeed),
        canSlowDown = teleprompterSpeed > com.jstar.g1companion.core.G1DisplayManager.MIN_AI_TELEPROMPTER_SPEED + 0.01f,
        canSpeedUp = teleprompterSpeed < com.jstar.g1companion.core.G1DisplayManager.MAX_AI_TELEPROMPTER_SPEED - 0.01f,
        onSlowDown = { aiAssistant.slowerTeleprompter() },
        onSpeedUp = { aiAssistant.fasterTeleprompter() },
        onOpenApiKeys = onOpenApiKeys,
        onStart = { aiAssistant.startSession() },
        onStop = { aiAssistant.stopSession() },
        onClear = { aiAssistant.clearChat() },
        onOpenModels = { pickingModel = true },
        onOpenSettings = { onOpenSettings?.invoke() },
        onNewChat = { aiAssistant.startNewChat() },
        onBack = onBack
    )
}

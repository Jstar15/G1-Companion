package com.jstar.g1companion.translator

import org.json.JSONArray
import org.json.JSONObject

/**
 * Minimal chat-completions client contract for the assistant's DeepSeek mode.
 *
 * The realtime assistant speaks a WebSocket audio protocol that DeepSeek does not offer, so a
 * deepseek-chat session runs as: speech -> local/cloud ASR -> this text request -> spoken answer.
 * The JSON body builder is pure so the request shape can be unit-tested without a network key.
 */
object DeepSeekChat {

    /** Keeps answers speakable: the assistant is used hands-free, so long essays are not helpful. */
    const val SYSTEM_PROMPT =
        "You are G1 Companion, a smart, concise hands-free voice assistant for smart glasses. " +
            "Answer in at most two short plain-text sentences unless the user asks for detail. " +
            "No markdown, no URLs, no bullet lists, no emoji - your reply is shown on smart glasses. " +
            "Use search_web immediately for live facts, sports tables/scores, weather, news, or prices. " +
            "Use find_place, start_navigation, open_live_translation, or open_transcribe when requested. " +
            "Never paste links; always state the actual answer directly."

    /**
     * Request body for one turn.
     *
     * @param history prior turns, oldest first (the current utterance is [userText])
     */
    fun buildRequestJson(
        model: String = TranslationEngine.MODEL_DEEPSEEK_CHAT,
        userText: String,
        history: List<Pair<Boolean, String>> = emptyList(),
        maxTokens: Int = 220
    ): JSONObject {
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
        // Only the tail of the conversation matters for a short spoken answer.
        history.takeLast(MAX_HISTORY_TURNS).forEach { (isUser, text) ->
            if (text.isBlank()) return@forEach
            messages.put(
                JSONObject()
                    .put("role", if (isUser) "user" else "assistant")
                    .put("content", text)
            )
        }
        messages.put(JSONObject().put("role", "user").put("content", userText.trim()))

        return JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.3)
            .put("max_tokens", maxTokens)
            .put("stream", false)
            .put("tools", com.jstar.g1companion.transcribe.AIToolRegistry.buildChatCompletionsToolsJson())
    }

    /** Extracts `choices[0].message.content` from a chat-completions response. */
    fun parseReply(body: String): String? = runCatching {
        JSONObject(body)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
            .trim()
            .takeIf { it.isNotEmpty() }
    }.getOrNull()

    /** A tool call the model asked for. */
    data class ToolCall(val id: String, val name: String, val arguments: String)

    /** The assistant message that carried a tool request, ready to be echoed back to the model. */
    fun assistantToolCallMessage(body: String): JSONObject? = runCatching {
        val message = JSONObject(body).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
        val calls = message.optJSONArray("tool_calls") ?: return null
        JSONObject()
            .put("role", "assistant")
            .put("content", JSONObject.NULL)
            .put("tool_calls", calls)
    }.getOrNull()

    /** Extracts `choices[0].message.tool_calls`, or null when the model answered directly. */
    fun parseToolCalls(body: String): List<ToolCall>? = runCatching {
        val message = JSONObject(body).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
        val calls = message.optJSONArray("tool_calls") ?: return null
        if (calls.length() == 0) return null
        (0 until calls.length()).map { i ->
            val call = calls.getJSONObject(i)
            val fn = call.getJSONObject("function")
            ToolCall(
                id = call.optString("id"),
                name = fn.optString("name"),
                arguments = fn.optString("arguments", "{}")
            )
        }
    }.getOrNull()

    /** `{"role":"tool",...}` message carrying one tool result back to the model. */
    fun toolResultMessage(callId: String, content: String): JSONObject = JSONObject()
        .put("role", "tool")
        .put("tool_call_id", callId)
        .put("content", content)

    const val MAX_HISTORY_TURNS = 8
}

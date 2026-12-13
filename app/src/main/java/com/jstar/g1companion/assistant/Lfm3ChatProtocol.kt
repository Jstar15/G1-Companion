package com.jstar.g1companion.assistant

import com.jstar.g1companion.transcribe.AIToolRegistry
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure, JVM unit-testable prompt builder and response/tool-call parser for Liquid AI's
 * **LFM3-1.7B-GGUF** local assistant.
 *
 * LFM3 uses ChatML (`<|im_start|>` / `<|im_end|>`) with `<tools>...</tools>` in the system
 * prompt, optional `<think>...</think>` reasoning blocks, and XML tool invocations:
 * ```
 * <tool_call>
 * <function=search_web>
 * <parameter=query>Nottingham weather today</parameter>
 * </function>
 * </tool_call>
 * ```
 * A JSON fallback (`{"name": "...", "arguments": {...}}`) inside `<tool_call>` is also accepted
 * so minor model formatting variations still execute reliably.
 */
object Lfm3ChatProtocol {

    const val MODEL_NAME = "Local LFM3-1.7B (Offline)"
    const val MODEL_FILE_NAME = "LFM3-1.7B-Q4_K_M.gguf"
    const val MODEL_DOWNLOAD_URL =
        "https://huggingface.co/LiquidAI/LFM3-1.7B-GGUF/resolve/main/LFM3-1.7B-Q4_K_M.gguf"

    const val MAX_HISTORY_TURNS = 6
    const val DEFAULT_TEMPERATURE = 0.1f
    const val DEFAULT_TOP_K = 50
    const val DEFAULT_REPEAT_PENALTY = 1.1f
    const val DEFAULT_MAX_TOKENS = 384

    data class Turn(
        val role: String, // "user", "assistant", "tool"
        val content: String
    )

    data class ParsedToolCall(
        val name: String,
        val argumentsJson: String
    )

    data class ParsedResponse(
        val visibleText: String,
        val toolCalls: List<ParsedToolCall>
    )

    /** OpenAI-style tool list matching [AIToolRegistry] wrapped for LFM3's `<tools>` block. */
    fun buildToolsSchemaJson(): String {
        val raw = AIToolRegistry.buildToolsJson()
        val wrapped = JSONArray()
        for (i in 0 until raw.length()) {
            val item = raw.getJSONObject(i)
            val fn = JSONObject()
                .put("name", item.getString("name"))
                .put("description", item.getString("description"))
                .put("parameters", item.getJSONObject("parameters"))
            wrapped.put(
                JSONObject()
                    .put("type", "function")
                    .put("function", fn)
            )
        }
        return wrapped.toString()
    }

    /**
     * Builds the full LFM3 ChatML prompt ready for `llama.cpp` completion.
     * Pre-closes `<think>\n</think>\n` only when [disableThinking] is true (faster on-glasses
     * replies when desired); by default lets LFM3 emit brief reasoning which we strip before HUD.
     */
    fun buildPrompt(
        turns: List<Turn>,
        disableThinking: Boolean = false
    ): String = buildString {
        append("<|startoftext|><|im_start|>system\n")
        append(
            "You are a fast, concise voice assistant running on Even Realities G1 smart glasses. " +
                "Keep final answers short (1-3 crisp sentences, plain text, no markdown bullets or emojis) " +
                "so they read cleanly on a tiny HUD.\n" +
                "For any current facts, weather, news, scores, prices, or anything you are unsure about, " +
                "call search_web first. For nearby places/distances call find_place. " +
                "To call a tool, output ONLY:\n" +
                "<tool_call>\n<function=TOOL_NAME>\n<parameter=PARAM_NAME>VALUE</parameter>\n</function>\n</tool_call>\n\n"
        )
        append("<tools>\n")
        append(buildToolsSchemaJson())
        append("\n</tools><|im_end|>\n")

        for (turn in turns.takeLast(MAX_HISTORY_TURNS * 2 + 4)) {
            append("<|im_start|>")
            append(turn.role)
            append('\n')
            append(turn.content.trim())
            append("<|im_end|>\n")
        }
        append("<|im_start|>assistant\n")
        if (disableThinking) {
            append("<think>\n</think>\n")
        }
    }

    /**
     * Strips `<think>...</think>` blocks (including an unclosed `<think>` during live streaming)
     * and `<tool_call>...</tool_call>` blocks so only clean user-facing text reaches the glasses.
     */
    fun stripHiddenBlocks(raw: String): String {
        var s = THINK_BLOCK_REGEX.replace(raw, "")
        val openThink = s.indexOf("<think>", ignoreCase = true)
        if (openThink >= 0) {
            s = s.substring(0, openThink)
        }
        s = TOOL_CALL_BLOCK_REGEX.replace(s, "")
        val openTool = s.indexOf("<tool_call>", ignoreCase = true)
        if (openTool >= 0) {
            s = s.substring(0, openTool)
        }
        return s
            .replace("<|im_end|>", "")
            .replace("<|endoftext|>", "")
            .trim()
    }

    /** Parses one assistant generation into optional tool calls + cleaned visible text. */
    fun parseResponse(raw: String): ParsedResponse {
        val calls = mutableListOf<ParsedToolCall>()
        for (match in TOOL_CALL_BLOCK_REGEX.findAll(raw)) {
            val body = match.groupValues[1].trim()
            parseSingleToolCall(body)?.let(calls::add)
        }
        val visible = stripHiddenBlocks(raw)
        return ParsedResponse(visibleText = visible, toolCalls = calls)
    }

    private fun parseSingleToolCall(body: String): ParsedToolCall? {
        // Primary LFM3 XML format: <function=name><parameter=k>v</parameter></function>
        val fnMatch = XML_FUNCTION_REGEX.find(body)
        if (fnMatch != null) {
            val name = fnMatch.groupValues[1].trim()
            val inner = fnMatch.groupValues[2]
            if (name.isEmpty()) return null
            val args = JSONObject()
            for (param in XML_PARAM_REGEX.findAll(inner)) {
                val key = param.groupValues[1].trim()
                val value = param.groupValues[2].trim()
                if (key.isNotEmpty()) args.put(key, value)
            }
            return ParsedToolCall(name = name, argumentsJson = args.toString())
        }

        // JSON fallback: {"name": "search_web", "arguments": {"query": "..."}}
        return runCatching {
            val obj = JSONObject(body)
            val name = obj.optString("name", "").trim()
            if (name.isEmpty()) return null
            val argsVal = obj.opt("arguments") ?: obj.opt("parameters")
            val argsJson = when (argsVal) {
                is JSONObject -> argsVal.toString()
                is String -> argsVal.trim().ifEmpty { "{}" }
                else -> "{}"
            }
            ParsedToolCall(name = name, argumentsJson = argsJson)
        }.getOrNull()
    }

    private val THINK_BLOCK_REGEX =
        Regex("<think>.*?</think>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val TOOL_CALL_BLOCK_REGEX =
        Regex("<tool_call>(.*?)</tool_call>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val XML_FUNCTION_REGEX =
        Regex("<function=([^>]+)>(.*?)</function>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val XML_PARAM_REGEX =
        Regex("<parameter=([^>]+)>(.*?)</parameter>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
}

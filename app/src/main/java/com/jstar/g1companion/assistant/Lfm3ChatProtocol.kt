package com.jstar.g1companion.assistant

import com.jstar.g1companion.transcribe.AIToolRegistry
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure, JVM unit-testable prompt builder and response/tool-call parser for Liquid AI's
 * **LFM2-1.2B-Tool-GGUF** local assistant.
 *
 * LFM2-1.2B-Tool uses ChatML (`<|im_start|>` / `<|im_end|>`) with:
 * - System tools: `List of tools: <|tool_list_start|>[...]<|tool_list_end|>`
 * - Pythonic tool invocations: `<|tool_call_start|>[search_web(query="Nottingham weather")]<|tool_call_end|>`
 * - Tool responses: `<|im_start|>tool\n<|tool_response_start|>{...}<|tool_response_end|><|im_end|>`
 *
 * Legacy XML (`<tool_call><function=...>`) and JSON fallbacks are also accepted for robustness.
 */
object Lfm3ChatProtocol {

    const val LEGACY_LFM3_MODEL_NAME = "Local LFM3-1.7B (Offline)"
    const val MODEL_NAME = "Local LFM2-1.2B Tool (Offline)"
    const val MODEL_FILE_NAME = "LFM2-1.2B-Tool-Q4_K_M.gguf"
    const val MODEL_DOWNLOAD_URL =
        "https://huggingface.co/LiquidAI/LFM2-1.2B-Tool-GGUF/resolve/main/LFM2-1.2B-Tool-Q4_K_M.gguf"

    const val MAX_HISTORY_TURNS = 4
    const val DEFAULT_TEMPERATURE = 0.1f
    const val DEFAULT_TOP_K = 50
    const val DEFAULT_REPEAT_PENALTY = 1.1f
    const val DEFAULT_MAX_TOKENS = 144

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

    /** Compact tool schema for LFM3's `<tools>` block (keeps prefill ~200 tokens = ~3s on phone CPU). */
    fun buildToolsSchemaJson(): String {
        val raw = AIToolRegistry.buildToolsJson()
        val compact = JSONArray()
        for (i in 0 until raw.length()) {
            val item = raw.getJSONObject(i)
            val name = item.getString("name")
            val shortDesc = when (name) {
                AIToolRegistry.TOOL_SEARCH_WEB -> "Search the internet for current weather, news, facts, scores, or prices."
                AIToolRegistry.TOOL_FIND_PLACE -> "Find nearby places and distance via GPS."
                AIToolRegistry.TOOL_START_NAVIGATION -> "Start turn-by-turn navigation."
                AIToolRegistry.TOOL_OPEN_LIVE_TRANSLATION -> "Open Live Translation."
                AIToolRegistry.TOOL_OPEN_TRANSCRIBE -> "Open Live Transcribe."
                else -> item.getString("description").take(60)
            }
            val origParams = item.getJSONObject("parameters")
            val slimProps = JSONObject()
            val origProps = origParams.optJSONObject("properties")
            if (origProps != null) {
                val keys = origProps.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val prop = origProps.getJSONObject(k)
                    val slimProp = JSONObject().put("type", prop.optString("type", "string"))
                    val propDesc = prop.optString("description", "").trim()
                    if (propDesc.isNotEmpty()) {
                        slimProp.put("description", propDesc.take(64))
                    }
                    prop.optJSONArray("enum")?.let { slimProp.put("enum", it) }
                    slimProps.put(k, slimProp)
                }
            }
            val slimParams = JSONObject()
                .put("type", "object")
                .put("properties", slimProps)
            origParams.optJSONArray("required")?.let { slimParams.put("required", it) }
            val fn = JSONObject()
                .put("name", name)
                .put("description", shortDesc)
                .put("parameters", slimParams)
            compact.put(fn)
        }
        return compact.toString()
    }

    /**
     * Builds the full LFM2-1.2B-Tool ChatML prompt ready for `llama.cpp` completion.
     *
     * When [includeTools] is false (used when live web data is already pre-fetched), the ~350-token
     * tool schema is omitted, cutting prompt prefill time by ~3x on phone CPU.
     */
    fun buildPrompt(
        turns: List<Turn>,
        disableThinking: Boolean = false,
        includeTools: Boolean = true
    ): String = buildString {
        append("<|startoftext|><|im_start|>system\n")
        if (includeTools) {
            append(
                "You are a helpful voice assistant for smart glasses with access to tools. " +
                    "Answer in 1-2 short plain-text sentences. When you need a tool, invoke it directly with no preamble.\n"
            )
            append("List of tools: <|tool_list_start|>")
            append(buildToolsSchemaJson())
            append("<|tool_list_end|><|im_end|>\n")
        } else {
            append(
                "You are a concise voice assistant for smart glasses. " +
                    "Answer directly in 1-2 short plain-text sentences using the provided live data. No links or markdown.<|im_end|>\n"
            )
        }

        for (turn in turns.takeLast(MAX_HISTORY_TURNS * 2 + 4)) {
            append("<|im_start|>")
            append(turn.role)
            append('\n')
            if (turn.role == "tool") {
                append("<|tool_response_start|>")
                append(turn.content.trim())
                append("<|tool_response_end|>")
            } else {
                append(turn.content.trim())
            }
            append("<|im_end|>\n")
        }
        append("<|im_start|>assistant\n")
        if (disableThinking) {
            // LFM2-1.2B-Tool is a non-thinking model; parameter kept for API compatibility.
        }
    }

    /**
     * Builds the incremental continuation suffix to append directly to the active KV cache
     * after a tool-call round, avoiding re-prefilling the system prompt and tool schema.
     *
     * Because `llama.cpp` stops generation on EOG (`<|im_end|>`) without decoding the EOG token,
     * the suffix closes the assistant turn with `<|im_end|>\n`, emits each tool response wrapped
     * in `<|tool_response_start|>...<|tool_response_end|>`, and opens the next assistant turn.
     */
    fun buildToolContinuationSuffix(toolResults: List<String>): String = buildString {
        append("<|im_end|>\n")
        for (result in toolResults) {
            append("<|im_start|>tool\n<|tool_response_start|>")
            append(result.trim())
            append("<|tool_response_end|><|im_end|>\n")
        }
        append("<|im_start|>assistant\n")
    }

    /**
     * Strips `<think>...</think>` blocks and `<tool_call>...</tool_call>` / `<|tool_call_start|>...`
     * blocks so only clean user-facing text reaches the glasses.
     */
    fun stripHiddenBlocks(raw: String): String {
        var s = THINK_BLOCK_REGEX.replace(raw, "")
        val openThink = s.indexOf("<think>", ignoreCase = true)
        if (openThink >= 0) s = s.substring(0, openThink)
        s = TOOL_CALL_BLOCK_REGEX.replace(s, "")
        s = LFM_PYTHONIC_TOOL_REGEX.replace(s, "")
        val openTool = s.indexOf("<tool_call>", ignoreCase = true)
        if (openTool >= 0) s = s.substring(0, openTool)
        val openPyTool = s.indexOf("<|tool_call_start|>", ignoreCase = true)
        if (openPyTool >= 0) s = s.substring(0, openPyTool)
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
        for (match in LFM_PYTHONIC_TOOL_REGEX.findAll(raw)) {
            val body = match.groupValues[1].trim()
            parsePythonicToolCalls(body).forEach(calls::add)
        }
        val visible = stripHiddenBlocks(raw)
        return ParsedResponse(visibleText = visible, toolCalls = calls)
    }

    /** Parses Liquid AI pythonic tool syntax: `[search_web(query="Nottingham weather")]`. */
    private fun parsePythonicToolCalls(body: String): List<ParsedToolCall> {
        val out = mutableListOf<ParsedToolCall>()
        for (callMatch in PYTHONIC_CALL_REGEX.findAll(body)) {
            val name = callMatch.groupValues[1].trim()
            val argsRaw = callMatch.groupValues[2]
            if (name.isEmpty()) continue
            val args = JSONObject()
            for (kv in PYTHONIC_ARG_REGEX.findAll(argsRaw)) {
                val key = kv.groupValues[1].trim()
                val value = kv.groupValues[2].ifEmpty { kv.groupValues[3] }
                if (key.isNotEmpty()) args.put(key, value)
            }
            out.add(ParsedToolCall(name = name, argumentsJson = args.toString()))
        }
        return out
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
    private val LFM_PYTHONIC_TOOL_REGEX =
        Regex("<\\|tool_call_start\\|>(.*?)<\\|tool_call_end\\|>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val PYTHONIC_CALL_REGEX =
        Regex("([a-zA-Z0-9_]+)\\(([^)]*)\\)")
    private val PYTHONIC_ARG_REGEX =
        Regex("([a-zA-Z0-9_]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')")
    private val XML_FUNCTION_REGEX =
        Regex("<function=([^>]+)>(.*?)</function>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val XML_PARAM_REGEX =
        Regex("<parameter=([^>]+)>(.*?)</parameter>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
}

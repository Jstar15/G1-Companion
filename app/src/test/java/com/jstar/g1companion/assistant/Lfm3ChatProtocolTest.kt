package com.jstar.g1companion.assistant

import com.jstar.g1companion.transcribe.AIToolCall
import com.jstar.g1companion.transcribe.AIToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Lfm3ChatProtocolTest {

    @Test
    fun `prompt includes LFM2-Tool ChatML framing, tool_list_start, and user turn`() {
        val prompt = Lfm3ChatProtocol.buildPrompt(
            turns = listOf(Lfm3ChatProtocol.Turn("user", "What is the weather in Nottingham?"))
        )
        assertTrue(prompt.startsWith("<|startoftext|><|im_start|>system\n"))
        assertTrue(prompt.contains("<|tool_list_start|>"))
        assertTrue(prompt.contains("<|tool_list_end|>"))
        assertTrue(prompt.contains("\"search_web\""))
        assertTrue(prompt.contains("\"find_place\""))
        assertTrue(prompt.contains("<|im_start|>user\nWhat is the weather in Nottingham?<|im_end|>\n"))
        assertTrue(prompt.endsWith("<|im_start|>assistant\n"))
    }

    @Test
    fun `parses LFM2-Tool pythonic search_web tool call`() {
        val raw = """<|tool_call_start|>[search_web(query="Nottingham weather today")]<|tool_call_end|>"""
        val parsed = Lfm3ChatProtocol.parseResponse(raw)
        assertEquals("", parsed.visibleText)
        assertEquals(1, parsed.toolCalls.size)
        assertEquals("search_web", parsed.toolCalls[0].name)

        val typed = AIToolRegistry.parseToolCall(parsed.toolCalls[0].name, parsed.toolCalls[0].argumentsJson)
        assertEquals(AIToolCall.SearchWeb("Nottingham weather today"), typed)
    }

    @Test
    fun `buildToolContinuationSuffix formats incremental KV-cache suffix`() {
        val suffix = Lfm3ChatProtocol.buildToolContinuationSuffix(listOf("""{"temp":"12C"}"""))
        assertEquals(
            "<|im_end|>\n<|im_start|>tool\n<|tool_response_start|>{\"temp\":\"12C\"}<|tool_response_end|><|im_end|>\n<|im_start|>assistant\n",
            suffix
        )
    }

    @Test
    fun `parses LFM3 XML search_web tool call and strips think block`() {
        val raw = """
            <think>
            The user wants current weather; I should search the web.
            </think>
            <tool_call>
            <function=search_web>
            <parameter=query>Nottingham weather today</parameter>
            </function>
            </tool_call><|im_end|>
        """.trimIndent()

        val parsed = Lfm3ChatProtocol.parseResponse(raw)
        assertEquals("", parsed.visibleText)
        assertEquals(1, parsed.toolCalls.size)
        assertEquals("search_web", parsed.toolCalls[0].name)

        val typed = AIToolRegistry.parseToolCall(parsed.toolCalls[0].name, parsed.toolCalls[0].argumentsJson)
        assertEquals(AIToolCall.SearchWeb("Nottingham weather today"), typed)
    }

    @Test
    fun `parses JSON fallback tool call inside tool_call tags`() {
        val raw = """
            <tool_call>
            {"name": "find_place", "arguments": {"query": "coffee shop", "mode": "walking"}}
            </tool_call>
        """.trimIndent()

        val parsed = Lfm3ChatProtocol.parseResponse(raw)
        assertEquals(1, parsed.toolCalls.size)
        val typed = AIToolRegistry.parseToolCall(parsed.toolCalls[0].name, parsed.toolCalls[0].argumentsJson)
        assertEquals(AIToolCall.FindPlace("coffee shop", "walking"), typed)
    }

    @Test
    fun `stripHiddenBlocks hides unclosed think and tool_call blocks during streaming`() {
        assertEquals("", Lfm3ChatProtocol.stripHiddenBlocks("<think>reasoning about weather"))
        assertEquals(
            "It is 12C and cloudy in Nottingham.",
            Lfm3ChatProtocol.stripHiddenBlocks("<think>done</think>\nIt is 12C and cloudy in Nottingham.<|im_end|>")
        )
        assertEquals(
            "Let me check.",
            Lfm3ChatProtocol.stripHiddenBlocks("Let me check.<tool_call><function=search_web>")
        )
    }
}

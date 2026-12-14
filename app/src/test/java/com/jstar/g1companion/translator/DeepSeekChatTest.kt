package com.jstar.g1companion.translator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The assistant's deepseek-chat mode sends one chat-completions request per utterance, so the body
 * shape (roles, history tail, token cap) and the reply parser are the parts worth pinning down.
 */
class DeepSeekChatTest {

    @Test
    fun `request carries the system prompt, history and current utterance in order`() {
        val body = DeepSeekChat.buildRequestJson(
            userText = "  what time is the train?  ",
            history = listOf(true to "hello", false to "hi, how can I help?")
        )
        val messages = body.getJSONArray("messages")
        assertEquals(4, messages.length())
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertTrue(messages.getJSONObject(0).getString("content").contains("G1 Companion"))
        assertEquals("user", messages.getJSONObject(1).getString("role"))
        assertEquals("hello", messages.getJSONObject(1).getString("content"))
        assertEquals("assistant", messages.getJSONObject(2).getString("role"))
        assertEquals("user", messages.getJSONObject(3).getString("role"))
        assertEquals("what time is the train?", messages.getJSONObject(3).getString("content"))
    }

    @Test
    fun `model, temperature and non-streaming are explicit`() {
        val body = DeepSeekChat.buildRequestJson(userText = "hi")
        assertEquals(TranslationEngine.MODEL_DEEPSEEK_CHAT, body.getString("model"))
        assertEquals(0.3, body.getDouble("temperature"), 0.0001)
        assertEquals(220, body.getInt("max_tokens"))
        assertTrue(!body.getBoolean("stream"))
    }

    @Test
    fun `history is capped so old turns cannot crowd out the current one`() {
        val history = (1..40).map { (it % 2 == 0) to "turn $it" }
        val body = DeepSeekChat.buildRequestJson(userText = "now", history = history)
        val messages = body.getJSONArray("messages")
        // system + MAX_HISTORY_TURNS + current
        assertEquals(1 + DeepSeekChat.MAX_HISTORY_TURNS + 1, messages.length())
        assertEquals("turn 40", messages.getJSONObject(DeepSeekChat.MAX_HISTORY_TURNS).getString("content"))
    }

    @Test
    fun `blank history entries are skipped`() {
        val body = DeepSeekChat.buildRequestJson(
            userText = "hi",
            history = listOf(true to "  ", false to "kept")
        )
        assertEquals(3, body.getJSONArray("messages").length())
    }

    @Test
    fun `reply parsing handles the normal shape, blank content and garbage`() {
        val ok = """{"choices":[{"message":{"role":"assistant","content":" The train leaves at six. "}}]}"""
        assertEquals("The train leaves at six.", DeepSeekChat.parseReply(ok))
        assertNull(DeepSeekChat.parseReply("""{"choices":[{"message":{"content":"   "}}]}"""))
        assertNull(DeepSeekChat.parseReply("not json"))
        assertNull(DeepSeekChat.parseReply(""))
    }

    // --- tool calling (parity with the realtime session) ---------------------------------------

    @Test
    fun `the request advertises every realtime tool in chat-completions shape`() {
        val tools = DeepSeekChat.buildRequestJson(userText = "hi").getJSONArray("tools")
        val names = (0 until tools.length()).map {
            tools.getJSONObject(it).getJSONObject("function").getString("name")
        }
        assertEquals(
            listOf("search_web", "find_place", "start_navigation", "open_live_translation", "open_transcribe"),
            names
        )
        val searchWeb = tools.getJSONObject(0)
        assertEquals("function", searchWeb.getString("type"))
        val params = searchWeb.getJSONObject("function").getJSONObject("parameters")
        assertEquals("object", params.getString("type"))
        assertTrue(params.getJSONObject("properties").has("query"))
    }

    @Test
    fun `tool calls are parsed out of a chat-completions reply`() {
        val body = """{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
            {"id":"call_1","type":"function","function":{"name":"start_navigation","arguments":"{\"destination\":\"Siam Paragon\",\"mode\":\"walking\"}"}}
        ]}}]}"""
        val calls = DeepSeekChat.parseToolCalls(body)
        assertEquals(1, calls?.size)
        assertEquals("call_1", calls!![0].id)
        assertEquals("start_navigation", calls[0].name)
        assertTrue(calls[0].arguments.contains("Siam Paragon"))
    }

    @Test
    fun `a plain answer reports no tool calls`() {
        val body = """{"choices":[{"message":{"role":"assistant","content":"Hello."}}]}"""
        assertNull(DeepSeekChat.parseToolCalls(body))
    }

    @Test
    fun `the assistant tool message and the tool result message round-trip`() {
        val body = """{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
            {"id":"call_9","type":"function","function":{"name":"search_web","arguments":"{\"query\":\"weather\"}"}}
        ]}}]}"""
        val assistant = DeepSeekChat.assistantToolCallMessage(body)
        assertEquals("assistant", assistant?.getString("role"))
        assertEquals(1, assistant?.getJSONArray("tool_calls")?.length())

        val result = DeepSeekChat.toolResultMessage("call_9", """{"summary":"rain"}""")
        assertEquals("tool", result.getString("role"))
        assertEquals("call_9", result.getString("tool_call_id"))
        assertTrue(result.getString("content").contains("rain"))
    }
}

package com.example.fahrplan.ui2.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One saved assistant conversation (the reference's month-grouped AI history rows). */
data class AssistantConversation(
    val id: Long,
    val startedAtMillis: Long,
    val title: String,
    val turns: Int
)

/** Pure title/grouping helpers for the assistant history; unit-tested without Android. */
object ConversationTitles {
    private const val MAX_TITLE = 60

    /** First user line becomes the row title, collapsed to a single line and clipped. */
    fun fromFirstUserLine(text: String): String {
        val single = text.replace(Regex("\\s+"), " ").trim()
        if (single.isEmpty()) return "Voice chat"
        return if (single.length <= MAX_TITLE) single else single.take(MAX_TITLE - 1).trimEnd() + "\u2026"
    }
}

class AssistantHistoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("ui2_assistant", Context.MODE_PRIVATE)

    fun all(): List<AssistantConversation> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                AssistantConversation(
                    id = o.getLong("id"),
                    startedAtMillis = o.getLong("startedAt"),
                    title = o.getString("title"),
                    turns = o.optInt("turns", 0)
                )
            }
        }.getOrDefault(emptyList())
    }

    fun save(conversation: AssistantConversation) {
        val existing = all().toMutableList()
        existing.add(0, conversation)
        write(existing)
    }

    /** Removes every stored conversation (used by Reset Options). */
    fun clear() = write(emptyList())

    private fun write(conversations: List<AssistantConversation>) {
        val array = JSONArray()
        conversations.forEach { c ->
            array.put(
                JSONObject()
                    .put("id", c.id)
                    .put("startedAt", c.startedAtMillis)
                    .put("title", c.title)
                    .put("turns", c.turns)
            )
        }
        prefs.edit().putString(KEY, array.toString()).apply()
    }

    private companion object {
        const val KEY = "conversations"
    }
}

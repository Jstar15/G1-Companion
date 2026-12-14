package com.jstar.g1companion.ui2.data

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

    private val store = PrefsJsonListStore(
        key = KEY,
        readRaw = { prefs.getString(KEY, null) },
        writeRaw = { json -> prefs.edit().putString(KEY, json).apply() },
        encode = { c ->
            JSONObject()
                .put("id", c.id)
                .put("startedAt", c.startedAtMillis)
                .put("title", c.title)
                .put("turns", c.turns)
        },
        decode = { o ->
            AssistantConversation(
                id = o.getLong("id"),
                startedAtMillis = o.getLong("startedAt"),
                title = o.getString("title"),
                turns = o.optInt("turns", 0)
            )
        }
    )

    fun all(): List<AssistantConversation> = store.all()

    fun save(conversation: AssistantConversation) {
        store.update { existing -> listOf(conversation) + existing }
    }

    fun delete(id: Long) = store.update { existing -> existing.filterNot { it.id == id } }

    /** Removes every stored conversation (used by Reset Options). */
    fun clear() = store.save(emptyList())

    private companion object {
        const val KEY = "conversations"
    }
}

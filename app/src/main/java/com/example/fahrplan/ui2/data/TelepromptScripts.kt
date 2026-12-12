package com.example.fahrplan.ui2.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One teleprompt script (the reference's `Files N` list). */
data class TelepromptScript(
    val id: Long,
    val title: String,
    val body: String,
    val updatedAtMillis: Long
)

/** Pure helpers shared by the list and the editor; unit-tested without Android. */
object TelepromptText {
    /** Derived title from the first non-blank line, clipped like the reference's file names. */
    fun titleFrom(body: String): String {
        val firstLine = body.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (firstLine.isEmpty()) return "Untitled"
        return if (firstLine.length <= 40) firstLine else firstLine.take(39).trimEnd() + "\u2026"
    }

    fun wordCount(body: String): Int =
        body.split(Regex("\\s+")).count { it.isNotBlank() }

    fun sorted(scripts: List<TelepromptScript>): List<TelepromptScript> =
        scripts.sortedByDescending { it.updatedAtMillis }
}

class TelepromptStore(context: Context) {
    private val prefs = context.getSharedPreferences("ui2_teleprompt", Context.MODE_PRIVATE)

    fun all(): List<TelepromptScript> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                TelepromptScript(
                    id = o.getLong("id"),
                    title = o.getString("title"),
                    body = o.getString("body"),
                    updatedAtMillis = o.getLong("updatedAt")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun upsert(script: TelepromptScript) {
        val existing = all().filterNot { it.id == script.id } + script
        write(TelepromptText.sorted(existing))
    }

    fun delete(id: Long) = write(all().filterNot { it.id == id })

    /** Removes every saved script (used by Reset Options). */
    fun clear() = write(emptyList())

    private fun write(scripts: List<TelepromptScript>) {
        val array = JSONArray()
        scripts.forEach { s ->
            array.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("body", s.body)
                    .put("updatedAt", s.updatedAtMillis)
            )
        }
        prefs.edit().putString(KEY, array.toString()).apply()
    }

    private companion object {
        const val KEY = "scripts"
    }
}

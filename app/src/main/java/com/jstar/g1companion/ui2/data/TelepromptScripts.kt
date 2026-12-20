package com.jstar.g1companion.ui2.data

import android.content.Context
import org.json.JSONObject

enum class TelepromptSort(val label: String) {
    LAST_MODIFIED("Last Modified"),
    CREATED_TIME("Created Time")
}

/** One teleprompt script (the reference's `Files N` list). */
data class TelepromptScript(
    val id: Long,
    val title: String,
    val body: String,
    val updatedAtMillis: Long,
    val createdAtMillis: Long = updatedAtMillis,
    val lastLineIndex: Int = 0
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

    fun sorted(
        scripts: List<TelepromptScript>,
        sortBy: TelepromptSort = TelepromptSort.LAST_MODIFIED
    ): List<TelepromptScript> = when (sortBy) {
        TelepromptSort.LAST_MODIFIED -> scripts.sortedByDescending { it.updatedAtMillis }
        TelepromptSort.CREATED_TIME -> scripts.sortedByDescending { it.createdAtMillis }
    }
}

class TelepromptStore(context: Context) {
    private val prefs = context.getSharedPreferences("ui2_teleprompt", Context.MODE_PRIVATE)

    private val store = PrefsJsonListStore(
        key = KEY,
        readRaw = { prefs.getString(KEY, null) },
        writeRaw = { json -> prefs.edit().putString(KEY, json).apply() },
        encode = { s ->
            JSONObject()
                .put("id", s.id)
                .put("title", s.title)
                .put("body", s.body)
                .put("updatedAt", s.updatedAtMillis)
                .put("createdAt", s.createdAtMillis)
                .put("lastLine", s.lastLineIndex)
        },
        decode = { o ->
            val updated = o.getLong("updatedAt")
            TelepromptScript(
                id = o.getLong("id"),
                title = o.getString("title"),
                body = o.getString("body"),
                updatedAtMillis = updated,
                createdAtMillis = o.optLong("createdAt", updated),
                lastLineIndex = o.optInt("lastLine", 0).coerceAtLeast(0)
            )
        }
    )

    fun all(sortBy: TelepromptSort = TelepromptSort.LAST_MODIFIED): List<TelepromptScript> {
        ensureDefaultScriptIfNeverSeeded()
        return TelepromptText.sorted(store.all(), sortBy)
    }

    fun upsert(script: TelepromptScript) {
        store.update { existing ->
            val prev = existing.firstOrNull { it.id == script.id }
            val merged = script.copy(
                createdAtMillis = prev?.createdAtMillis ?: script.createdAtMillis,
                lastLineIndex = if (prev != null && prev.body == script.body) {
                    maxOf(script.lastLineIndex, prev.lastLineIndex)
                } else {
                    script.lastLineIndex
                }
            )
            TelepromptText.sorted(existing.filterNot { it.id == script.id } + merged)
        }
    }

    fun updateLastLine(id: Long, lineIndex: Int) {
        val clamped = lineIndex.coerceAtLeast(0)
        store.update { existing ->
            existing.map { if (it.id == id) it.copy(lastLineIndex = clamped) else it }
        }
    }

    fun delete(id: Long) = store.update { existing -> existing.filterNot { it.id == id } }

    fun deleteAll(ids: Set<Long>) = store.update { existing -> existing.filterNot { it.id in ids } }

    /** Removes every saved script (used by Reset Options). */
    fun clear() = store.save(emptyList())

    private fun ensureDefaultScriptIfNeverSeeded() {
        if (prefs.getBoolean(KEY_SEEDED, false)) return
        prefs.edit().putBoolean(KEY_SEEDED, true).apply()
        if (store.all().isNotEmpty()) return
        val now = System.currentTimeMillis()
        store.save(
            listOf(
                TelepromptScript(
                    id = now,
                    title = "Put them on. See what matters.",
                    body = DEFAULT_WELCOME_BODY,
                    updatedAtMillis = now,
                    createdAtMillis = now,
                    lastLineIndex = 0
                )
            )
        )
    }

    private companion object {
        const val KEY = "scripts"
        const val KEY_SEEDED = "welcome_seeded"
        const val DEFAULT_WELCOME_BODY =
            "Welcome to G1.\n\n" +
                "You're holding the first eyewear ever designed to blend stunning aesthetics, " +
                "amazing wearability and useful functionality.\n\n" +
                "At Even Realities we continuously explore the human relationship with technology. " +
                "And our breakthrough is a pair of glasses that are unique, clever and capable but " +
                "are still everyday glasses. The ones you'll reach for every morning and want to " +
                "wear all day.\n\n" +
                "No longer is being connected or focused on real life a choice. It's a seamless " +
                "blend. A merging of worlds, with you in control.\n\n" +
                "So you can see what matters. When it matters."
    }
}

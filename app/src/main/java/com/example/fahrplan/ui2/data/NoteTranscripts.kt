package com.example.fahrplan.ui2.data

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Transcripts for recorded Quick Notes, stored beside the note list (keyed by file name) so a note
 * keeps its text after restarts. Titles are derived from the transcript like the reference app does.
 */
object NoteTitles {

    /** Short title from a transcript: the first few words, sentence-cased, capped. */
    fun fromTranscript(transcript: String, maxWords: Int = 6, maxChars: Int = 42): String? {
        val clean = transcript.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return null
        val words = clean.split(" ").filter { it.isNotBlank() }
        if (words.isEmpty()) return null
        var title = words.take(maxWords).joinToString(" ")
        if (title.length > maxChars) {
            title = title.take(maxChars).trimEnd()
        }
        // Do not cut mid-word when we truncated by characters.
        if (title.length < clean.length && !clean.startsWith(title)) {
            title = title.substringBeforeLast(' ', title)
        }
        title = title.trimEnd(' ', '.', ',', ';', ':')
        if (title.isEmpty()) return null
        return title.replaceFirstChar { it.uppercaseChar() }
    }

    /** One-line snippet for the list row. */
    fun snippet(transcript: String, maxChars: Int = 72): String? {
        val clean = transcript.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return null
        return if (clean.length <= maxChars) clean else clean.take(maxChars).trimEnd() + "\u2026"
    }
}

class NoteTranscripts(context: Context) {
    private val file = File(context.filesDir, "note_transcripts.json")

    fun all(): Map<String, String> = runCatching {
        if (!file.exists()) return emptyMap()
        val json = JSONObject(file.readText())
        json.keys().asSequence().associateWith { json.optString(it).orEmpty() }
    }.getOrDefault(emptyMap())

    fun get(noteKey: String): String? = all()[noteKey]

    fun put(noteKey: String, transcript: String) {
        val current = all().toMutableMap()
        if (transcript.isBlank()) current.remove(noteKey) else current[noteKey] = transcript
        runCatching {
            val json = JSONObject()
            current.forEach { (key, value) -> json.put(key, value) }
            file.writeText(json.toString())
        }
    }

    fun remove(noteKey: String) = put(noteKey, "")

    fun clear() {
        runCatching { if (file.exists()) file.delete() }
    }

    fun rename(oldKey: String, newKey: String) {
        val current = all().toMutableMap()
        val value = current.remove(oldKey) ?: return
        current[newKey] = value
        runCatching {
            val json = JSONObject()
            current.forEach { (key, value) -> json.put(key, value) }
            file.writeText(json.toString())
        }
    }
}

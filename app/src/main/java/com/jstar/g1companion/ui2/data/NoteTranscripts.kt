package com.jstar.g1companion.ui2.data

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
            // Cut on a word boundary so a character cap never leaves half a word on the lens.
            val head = title.take(maxChars)
            title = head.substringBeforeLast(' ', "").ifBlank { head }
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

    @Synchronized
    fun all(): Map<String, String> = runCatching {
        if (!file.exists()) return emptyMap()
        val json = JSONObject(file.readText())
        json.keys().asSequence().associateWith { json.optString(it).orEmpty() }
    }.getOrDefault(emptyMap())

    fun get(noteKey: String): String? = all()[noteKey]

    @Synchronized
    fun put(noteKey: String, transcript: String) {
        val current = all().toMutableMap()
        if (transcript.isBlank()) current.remove(noteKey) else current[noteKey] = transcript
        writeAtomic(current)
    }

    fun remove(noteKey: String) = put(noteKey, "")

    @Synchronized
    fun clear() {
        runCatching { if (file.exists()) file.delete() }
    }

    @Synchronized
    fun rename(oldKey: String, newKey: String) {
        val current = all().toMutableMap()
        val value = current.remove(oldKey) ?: return
        current[newKey] = value
        writeAtomic(current)
    }

    /**
     * Writes through a temp file and renames it into place.
     *
     * `File.writeText` truncates the real file first, so a kill mid-write (the process can be
     * stopped while a note is being transcribed) left a truncated/invalid JSON and every previous
     * transcript was lost.
     */
    private fun writeAtomic(entries: Map<String, String>) {
        runCatching {
            val json = JSONObject()
            entries.forEach { (key, value) -> json.put(key, value) }
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(json.toString())
            if (!temp.renameTo(file)) {
                // renameTo fails on some filesystems when the target exists.
                file.delete()
                if (!temp.renameTo(file)) {
                    temp.copyTo(file, overwrite = true)
                    temp.delete()
                }
            }
        }
    }
}

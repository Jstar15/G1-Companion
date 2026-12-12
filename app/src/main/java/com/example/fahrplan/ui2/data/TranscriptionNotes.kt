package com.example.fahrplan.ui2.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One saved transcription session (the reference's month-grouped "Note" rows). */
data class TranscriptionNote(
    val id: Long,
    val startedAtMillis: Long,
    val durationSeconds: Long,
    val text: String
)

/** Pure formatting/grouping used by the Transcribe page; unit-tested without Android. */
object NoteFormat {

    /** e.g. `05/12/2026` */
    fun date(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(epochMillis).atZone(zone)
            .format(DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.UK))

    /** e.g. `15:32` */
    fun clock(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(epochMillis).atZone(zone)
            .format(DateTimeFormatter.ofPattern("HH:mm", Locale.UK))

    /** e.g. `2026-12` */
    fun monthKey(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(epochMillis).atZone(zone)
            .format(DateTimeFormatter.ofPattern("yyyy-MM", Locale.UK))

    /** e.g. `December 2026` */
    fun monthLabel(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(epochMillis).atZone(zone)
            .format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK))

    /** `12 sec`, `4 min 05 sec` */
    fun duration(seconds: Long): String {
        if (seconds < 60) return "$seconds sec"
        val minutes = seconds / 60
        val rest = seconds % 60
        return "%d min %02d sec".format(Locale.UK, minutes, rest)
    }

    /** Newest first, grouped by calendar month, preserving order inside a group. */
    fun groupByMonth(notes: List<TranscriptionNote>): List<Pair<String, List<TranscriptionNote>>> {
        val sorted = notes.sortedByDescending { it.startedAtMillis }
        val order = sorted.map { monthKey(it.startedAtMillis) }.distinct()
        return order.map { key ->
            key to sorted.filter { monthKey(it.startedAtMillis) == key }
        }
    }
}

/** Local, offline store for saved transcription sessions (SharedPreferences JSON). */
class TranscriptionNoteStore(context: Context) {
    private val prefs = context.getSharedPreferences("ui2_notes", Context.MODE_PRIVATE)

    fun all(): List<TranscriptionNote> {
        val raw = prefs.getString(KEY_NOTES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                TranscriptionNote(
                    id = o.getLong("id"),
                    startedAtMillis = o.getLong("startedAt"),
                    durationSeconds = o.getLong("duration"),
                    text = o.getString("text")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun save(note: TranscriptionNote) {
        val existing = all().toMutableList()
        existing.add(0, note)
        write(existing)
    }

    fun delete(id: Long) = write(all().filterNot { it.id == id })

    /** Removes every saved note (used by Reset Options). */
    fun clear() = write(emptyList())

    private fun write(notes: List<TranscriptionNote>) {
        val array = JSONArray()
        notes.forEach { note ->
            array.put(
                JSONObject()
                    .put("id", note.id)
                    .put("startedAt", note.startedAtMillis)
                    .put("duration", note.durationSeconds)
                    .put("text", note.text)
            )
        }
        prefs.edit().putString(KEY_NOTES, array.toString()).apply()
    }

    private companion object {
        const val KEY_NOTES = "notes"
    }
}

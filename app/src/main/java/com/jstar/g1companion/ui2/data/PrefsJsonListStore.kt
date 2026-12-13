package com.jstar.g1companion.ui2.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Generic JSON-array store over a SharedPreferences string.
 *
 * Every store used to wrap the whole array in one `runCatching`: a single corrupt record made
 * `all()` return an empty list, and the next `upsert`/`delete` then wrote that empty list back and
 * permanently wiped every saved script, note and chat.
 *
 * Parsing is per element now, so one bad record is skipped and the rest survive. The encode/decode
 * lambdas keep this testable without Android.
 */
class PrefsJsonListStore<T>(
    private val key: String,
    private val readRaw: () -> String?,
    private val writeRaw: (String) -> Unit,
    private val encode: (T) -> JSONObject,
    private val decode: (JSONObject) -> T
) {
    /** Parses a raw JSON array, skipping records that cannot be decoded. */
    fun parseAll(raw: String?): List<T> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<T>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val item = runCatching { decode(obj) }.getOrNull() ?: continue
            out.add(item)
        }
        return out
    }

    fun all(): List<T> = parseAll(readRaw())

    fun encodeAll(items: List<T>): String {
        val array = JSONArray()
        items.forEach { item ->
            runCatching { array.put(encode(item)) }
        }
        return array.toString()
    }

    @Synchronized
    fun save(items: List<T>) {
        writeRaw(encodeAll(items))
    }

    /** Applies [transform] to the current list and stores the result atomically. */
    @Synchronized
    fun update(transform: (List<T>) -> List<T>) {
        writeRaw(encodeAll(transform(all())))
    }
}

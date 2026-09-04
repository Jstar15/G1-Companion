package com.g1.companion.v2.buffers

import com.g1.companion.v2.dto.Subtitle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.LinkedList

/**
 * Thread-safe buffer for finalized subtitles, exposing state flow to UI.
 */
class SubtitleBuffer private constructor() {

    private val subtitleList = Collections.synchronizedList(LinkedList<Subtitle>())
    private val maxCapacity = 200

    private val _subtitlesState = MutableStateFlow<List<Subtitle>>(emptyList())
    val subtitlesState: StateFlow<List<Subtitle>> = _subtitlesState.asStateFlow()

    fun addSubtitle(subtitle: Subtitle) {
        synchronized(subtitleList) {
            subtitleList.add(subtitle)
            if (subtitleList.size > maxCapacity) {
                subtitleList.removeAt(0)
            }
            _subtitlesState.value = ArrayList(subtitleList)
        }
    }

    fun getLastSubtitles(count: Int): List<Subtitle> {
        synchronized(subtitleList) {
            val size = subtitleList.size
            if (size == 0) return emptyList()
            val start = (size - count).coerceAtLeast(0)
            return ArrayList(subtitleList.subList(start, size))
        }
    }

    fun getLastSubtitlesFormatted(count: Int): String {
        val lastSubs = getLastSubtitles(count)
        if (lastSubs.isEmpty()) return ""
        return lastSubs.joinToString("\n") { "${it.originalText} -> ${it.translatedText}" }
    }

    fun clear() {
        synchronized(subtitleList) {
            subtitleList.clear()
            _subtitlesState.value = emptyList()
        }
    }

    companion object {
        val instance: SubtitleBuffer by lazy { SubtitleBuffer() }
    }
}

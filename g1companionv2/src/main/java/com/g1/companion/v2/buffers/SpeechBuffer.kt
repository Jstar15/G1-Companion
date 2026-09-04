package com.g1.companion.v2.buffers

import com.g1.companion.v2.dto.Speech
import java.util.Collections
import java.util.LinkedList

/**
 * Thread-safe buffer for raw transcribed speech segments awaiting translation.
 */
class SpeechBuffer private constructor() {

    private val speechList = Collections.synchronizedList(LinkedList<Speech>())
    private val maxCapacity = 200

    fun addSpeech(speech: Speech) {
        synchronized(speechList) {
            speechList.add(speech)
            if (speechList.size > maxCapacity) {
                speechList.removeAt(0)
            }
        }
    }

    fun getSpeeches(): MutableList<Speech> {
        return speechList
    }

    fun pollSpeech(): Speech? {
        synchronized(speechList) {
            return if (speechList.isNotEmpty()) speechList.removeAt(0) else null
        }
    }

    fun clear() {
        speechList.clear()
    }

    companion object {
        val instance: SpeechBuffer by lazy { SpeechBuffer() }
    }
}

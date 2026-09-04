package com.g1.companion.v2.buffers

import com.g1.companion.v2.dto.AudioPacket
import java.util.Collections
import java.util.LinkedList

/**
 * Thread-safe buffer for raw audio packets.
 */
class AudioBuffer private constructor() {

    private val audioList = Collections.synchronizedList(LinkedList<AudioPacket>())
    private val maxCapacity = 500

    fun addAudio(packet: AudioPacket) {
        synchronized(audioList) {
            audioList.add(packet)
            if (audioList.size > maxCapacity) {
                audioList.removeAt(0)
            }
        }
    }

    fun pollAudio(): AudioPacket? {
        synchronized(audioList) {
            return if (audioList.isNotEmpty()) audioList.removeAt(0) else null
        }
    }

    fun clear() {
        audioList.clear()
    }

    val size: Int get() = audioList.size

    companion object {
        val instance: AudioBuffer by lazy { AudioBuffer() }
    }
}

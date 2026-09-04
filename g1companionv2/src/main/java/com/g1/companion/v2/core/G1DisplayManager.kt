package com.g1.companion.v2.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

class G1DisplayManager(private val scope: CoroutineScope) {

    private val lineQueue = Channel<String>(Channel.UNLIMITED)
    private val displayMutex = Mutex()

    @Volatile private var connectedG1: G1? = null
    private val activeLines = mutableListOf<String>()

    fun setG1(g1: G1?) {
        this.connectedG1 = g1
    }

    fun displayText(text: String) {
        if (text.isBlank()) return
        scope.launch(Dispatchers.Default) {
            lineQueue.send(text)
        }
    }

    fun clear() {
        scope.launch(Dispatchers.Default) {
            synchronized(activeLines) { activeLines.clear() }
            displayMutex.withLock {
                connectedG1?.stopDisplaying()
            }
        }
    }

    init {
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                val line = lineQueue.receive()
                if (line.isNotBlank()) {
                    synchronized(activeLines) {
                        activeLines.add(line)
                        if (activeLines.size > 3) activeLines.removeAt(0)
                    }
                    displayMutex.withLock {
                        connectedG1?.displayTextPage(listOf(line))
                    }
                }
            }
        }
    }
}

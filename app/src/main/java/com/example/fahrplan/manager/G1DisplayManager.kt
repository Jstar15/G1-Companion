package com.example.fahrplan.manager

import android.util.Log
import com.example.fahrplan.core.G1
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/**
 * Manages the scrolling display of text on the G1 glasses.
 * Text is added line-by-line, shifting old lines up as new ones arrive.
 * Includes a 2-second heartbeat to keep the hardware audio/display session alive.
 */
class G1DisplayManager(private val scope: CoroutineScope) {
    private val lineQueue = Channel<String>(Channel.UNLIMITED)
    private var connectedG1: G1? = null
    private val activeLines = mutableListOf<String>()
    private val MAX_LINES = 4

    @Volatile
    private var lastUpdateTimestamp = 0L

    init {
        // 1. Main Display Rendering Loop
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                try {
                    val incoming = lineQueue.receive()
                    val maxChars = 32

                    // Smart merging: try to append to the last line if possible
                    synchronized(activeLines) {
                        if (activeLines.isNotEmpty()) {
                            val lastLine = activeLines.last()
                            if (lastLine.length + 1 + incoming.length <= maxChars) {
                                activeLines[activeLines.size - 1] = "$lastLine $incoming"
                            } else {
                                activeLines.add(incoming)
                            }
                        } else {
                            activeLines.add(incoming)
                        }

                        if (activeLines.size > MAX_LINES) {
                            activeLines.removeAt(0)
                        }
                    }

                    lastUpdateTimestamp = System.currentTimeMillis()
                    val currentUpdateId = lastUpdateTimestamp

                    connectedG1?.let { g1 ->
                        val snapshot = synchronized(activeLines) { activeLines.toList() }
                        Log.d("G1DisplayManager", "Updating glasses with: $snapshot")
                        g1.displayTextPage(snapshot)

                        val displayTimeMs = (600 + (incoming.length * 25)).coerceIn(1000, 3000).toLong()
                        delay(displayTimeMs.milliseconds)

                        // Auto-clear logic: If no more lines arrive for 10 seconds, clear the HUD
                        scope.launch {
                            delay(10000.milliseconds)
                            // Safe check if queue is empty
                            val nextPeek = lineQueue.tryReceive()
                            if (nextPeek.isFailure && lastUpdateTimestamp == currentUpdateId) {
                                clearDisplayOnly()
                            } else if (nextPeek.isSuccess) {
                                // Put it back immediately
                                nextPeek.getOrNull()?.let { lineQueue.send(it) }
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e("G1DisplayManager", "Error in display loop", e)
                    delay(1000.milliseconds)
                }
            }
        }

        // 2. The Keep-Alive Heartbeat Loop
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(2000.milliseconds)
                val timeSinceLastUpdate = System.currentTimeMillis() - lastUpdateTimestamp

                // If 2 seconds have passed since the last render, send a heartbeat
                if (timeSinceLastUpdate >= 2000 && connectedG1 != null) {
                    val snapshot = synchronized(activeLines) { activeLines.toList() }

                    // Only pulse the heartbeat if we actually have text on the screen
                    if (snapshot.isNotEmpty()) {
                        Log.d("G1DisplayManager", "Heartbeat triggered: Resending active lines to keep audio alive.")
                        connectedG1?.displayTextPage(snapshot)

                        // We do NOT update lastUpdateTimestamp here, so the auto-clear
                        // logic in the main loop can still trigger after 10 seconds of true inactivity.
                    }
                }
            }
        }
    }

    fun setG1(g1: G1?) {
        this.connectedG1 = g1
        // If we just reconnected, push the current lines immediately
        if (g1 != null) {
            val snapshot = synchronized(activeLines) { activeLines.toList() }
            if (snapshot.isNotEmpty()) {
                scope.launch {
                    g1.displayTextPage(snapshot)
                    lastUpdateTimestamp = System.currentTimeMillis()
                }
            }
        }
    }

    fun enqueue(text: String) {
        val lines = splitIntoLines(text)
        scope.launch {
            for (line in lines) {
                lineQueue.send(line)
            }
        }
    }

    fun clear() {
        synchronized(activeLines) {
            activeLines.clear()
        }
        lastUpdateTimestamp = System.currentTimeMillis()
        while (lineQueue.tryReceive().isSuccess) { /* Flush */ }
        clearDisplayOnly()
    }

    private fun clearDisplayOnly() {
        scope.launch {
            connectedG1?.stopDisplaying()
        }
    }

    private fun splitIntoLines(text: String): List<String> {
        val maxCharsPerLine = 32
        val lines = mutableListOf<String>()
        val words = text.trim().split(Regex("\\s+"))

        var currentLine = StringBuilder()

        for (word in words) {
            if (word.isEmpty()) continue

            if (currentLine.isEmpty()) {
                currentLine.append(word)
            } else if (currentLine.length + 1 + word.length <= maxCharsPerLine) {
                currentLine.append(" ").append(word)
            } else {
                lines.add(currentLine.toString())
                currentLine = StringBuilder(word)
            }
        }

        if (currentLine.isNotEmpty()) lines.add(currentLine.toString())
        return lines
    }
}
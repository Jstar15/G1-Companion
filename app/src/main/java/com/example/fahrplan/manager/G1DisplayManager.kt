package com.example.fahrplan.manager

import android.util.Log
import com.example.fahrplan.core.G1
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Manages the scrolling display of text on the G1 glasses.
 *
 * Operates as a teleprompter: lines are queued individually and displayed
 * sequentially with a reading delay.
 * When the queue is empty AND the microphone is actively listening, it pulses
 * a keep-alive ping (., .., ...) every 3 seconds. When the microphone turns off,
 * it instantly clears the display and goes to sleep.
 */
class G1DisplayManager(private val scope: CoroutineScope) {
    private val lineQueue = Channel<String>(Channel.UNLIMITED)
    private val displayMutex = Mutex()

    @Volatile
    private var connectedG1: G1? = null

    private val activeLines = mutableListOf<String>()

    // Cache the last sent state to prevent redundant hardware writes
    private var lastDisplayedSnapshot: List<String> = emptyList()

    // Tracks the keep-alive animation state
    private var pingDotCount = 0

    @Volatile
    private var isMicListening = false

    init {
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                // Determine the current state of the display
                val (isScreenEmpty, isScrollingOff) = synchronized(activeLines) {
                    Pair(
                        activeLines.isEmpty(),
                        activeLines.isNotEmpty() && activeLines.last().isBlank()
                    )
                }

                // Calculate timeout based on state
                val timeout = when {
                    isScreenEmpty && isMicListening -> KEEP_ALIVE_INTERVAL_MS
                    isScreenEmpty && !isMicListening -> Long.MAX_VALUE // Sleep forever to save battery
                    isScrollingOff -> SCROLL_SPEED_MS
                    else -> KEEP_ALIVE_INTERVAL_MS // Queue just emptied! Give 3 extra seconds to read
                }

                val line = if (timeout == Long.MAX_VALUE) {
                    lineQueue.receive() // Suspend indefinitely until woken up
                } else {
                    withTimeoutOrNull(timeout) { lineQueue.receive() }
                }

                // Handle the internal state-change interruption signal
                if (line != null && line == WAKE_UP_SIGNAL) {
                    val currentSnapshot = synchronized(activeLines) { activeLines.toList() }
                    if (currentSnapshot.isEmpty() || currentSnapshot.all { it.isBlank() }) {
                        if (isMicListening) {
                            pingDotCount = 1
                            // Subtle ping: only on the first line
                            val pingSnapshot = mutableListOf(".")
                            repeat(MAX_LINES - 1) { pingSnapshot.add("") }
                            displaySnapshot(pingSnapshot)
                        } else {
                            pingDotCount = 0
                            clearDisplayOnly()
                        }
                    } else if (isMicListening) {
                        // Resend current text immediately as keep-alive when mic state changes
                        displaySnapshot(currentSnapshot, force = true)
                    }
                    continue // Loop back to recalculate timeout
                }

                if (line == null) {
                    // Timeout reached. Check if we need to scroll off or show the listening ping.
                    val (snapshot, isIdle) = synchronized(activeLines) {
                        if (activeLines.isEmpty() || activeLines.all { it.isBlank() }) {
                            activeLines.clear() // All text is gone
                            Pair(emptyList<String>(), true)
                        } else if (isMicListening) {
                            // If still listening, keep current text on screen as keep-alive
                            Pair(activeLines.toList(), false)
                        } else {
                            // Mic is off, scroll old text off
                            activeLines.add(" ")
                            while (activeLines.size > MAX_LINES) {
                                activeLines.removeAt(0)
                            }
                            Pair(activeLines.toList(), false)
                        }
                    }

                    if (isIdle) {
                        if (isMicListening) {
                            // Display the keep-alive indicator: ., .., ... every 3 seconds
                            pingDotCount = (pingDotCount % 3) + 1
                            // Subtle ping: only on the first line
                            val pingSnapshot = mutableListOf(".".repeat(pingDotCount))
                            repeat(MAX_LINES - 1) { pingSnapshot.add("") }
                            displaySnapshot(pingSnapshot)
                        } else {
                            // Display is idle and mic is off. Clear it.
                            pingDotCount = 0
                            clearDisplayOnly()
                        }
                    } else {
                        // Resend if listening (keep-alive), or show scrolled snapshot if not
                        displaySnapshot(snapshot, force = isMicListening)
                    }
                    continue
                }

                if (line.isBlank()) continue

                // Normal text arrived - reset the ping state
                pingDotCount = 0
                val snapshot = synchronized(activeLines) {
                    activeLines.add(line)

                    while (activeLines.size > MAX_LINES) {
                        activeLines.removeAt(0)
                    }

                    activeLines.toList()
                }

                displaySnapshot(snapshot)

                // Steady reading pace before pulling the next line
                delay(SCROLL_SPEED_MS)
            }
        }
    }

    fun setG1(g1: G1?) {
        connectedG1 = g1

        if (g1 != null) {
            val snapshot = synchronized(activeLines) { activeLines.toList() }
            if (snapshot.isNotEmpty()) {
                scope.launch(Dispatchers.Default) {
                    displayMutex.withLock { lastDisplayedSnapshot = emptyList() }
                    displaySnapshot(snapshot)
                }
            }
        }
    }

    /**
     * Updates the microphone state.
     * When true, shows active dots. When false, instantly clears them.
     */
    fun setMicListening(isListening: Boolean) {
        if (isMicListening == isListening) return
        isMicListening = isListening

        if (!isListening) {
            pingDotCount = 0
        }

        // Send a hidden signal to instantly wake up the display loop and apply the state
        lineQueue.trySend(WAKE_UP_SIGNAL)
    }

    fun enqueue(text: String) {
        val lines = splitIntoLines(text)
        lines.forEach {
            lineQueue.trySend(it)
        }
    }

    fun clear() {
        synchronized(activeLines) {
            activeLines.clear()
        }

        // Instantly drain any pending lines in the teleprompter queue
        while (lineQueue.tryReceive().isSuccess) { }

        clearDisplayOnly()
    }

    private suspend fun displaySnapshot(snapshot: List<String>, force: Boolean = false) {
        displayMutex.withLock {
            if (!force && snapshot == lastDisplayedSnapshot) return

            val g1 = connectedG1 ?: return

            Log.d("G1DisplayManager", "Hardware update triggered: $snapshot")
            val success = g1.displayTextPage(snapshot)
            if (success) {
                lastDisplayedSnapshot = snapshot
            }
        }
    }

    private fun clearDisplayOnly() {
        scope.launch(Dispatchers.Default) {
            displayMutex.withLock {
                val hasNewText = synchronized(activeLines) { activeLines.isNotEmpty() }
                if (hasNewText) {
                    Log.d("G1DisplayManager", "Clear aborted: New text arrived in the queue.")
                    return@withLock
                }

                if (lastDisplayedSnapshot.isEmpty()) return@withLock

                Log.d("G1DisplayManager", "Hardware update triggered: [CLEAR SCREEN]")
                connectedG1?.stopDisplaying()
                lastDisplayedSnapshot = emptyList()
            }
        }
    }

    private fun splitIntoLines(text: String): List<String> {
        val words = text.replace(Regex("\\s+"), " ").trim().split(" ")
        if (words.isEmpty() || words.first().isEmpty()) return emptyList()

        val lines = mutableListOf<String>()
        var currentLine = StringBuilder()

        for (word in words) {
            var remainingWord = word

            while (remainingWord.length > MAX_CHARS_PER_LINE) {
                if (currentLine.isNotEmpty()) {
                    lines.add(currentLine.toString())
                    currentLine = StringBuilder()
                }

                lines.add(remainingWord.take(MAX_CHARS_PER_LINE))
                remainingWord = remainingWord.drop(MAX_CHARS_PER_LINE)
            }

            if (remainingWord.isEmpty()) continue

            if (currentLine.isEmpty()) {
                currentLine.append(remainingWord)
            } else if (currentLine.length + 1 + remainingWord.length <= MAX_CHARS_PER_LINE) {
                currentLine.append(" ").append(remainingWord)
            } else {
                lines.add(currentLine.toString())
                currentLine = StringBuilder(remainingWord)
            }
        }

        if (currentLine.isNotEmpty()) {
            lines.add(currentLine.toString())
        }

        return lines
    }

    private companion object {
        private const val MAX_LINES = 4
        private const val MAX_CHARS_PER_LINE = 33
        private const val SCROLL_SPEED_MS = 800L
        private const val KEEP_ALIVE_INTERVAL_MS = 6000L
        private const val WAKE_UP_SIGNAL = "\u0000" // Hidden internal signal to interrupt coroutine
    }
}
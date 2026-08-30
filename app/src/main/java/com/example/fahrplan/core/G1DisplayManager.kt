package com.example.fahrplan.core

import android.graphics.Paint
import android.text.TextPaint
import android.util.Log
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
 * Manages the display of text on the G1 glasses.
 *
 * Supports two distinct display modes:
 * 1. Standard Latin Languages (English, German, French, Spanish, etc.):
 *    Uses the native HUD text page (0x4E) with teleprompter line-by-line scrolling history.
 *
 * 2. Unsupported / Complex Script Languages (Thai, Arabic, Chinese, Japanese, Korean, etc.) or Force Bitmap:
 *    Renders the current phrase directly into a 1-bit BMP image without teleprompter history
 *    for maximum readability and low latency.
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

    @Volatile
    var forceBitmapMode: Boolean = false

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
                            val pingSnapshot = mutableListOf(".")
                            repeat(MAX_LINES - 1) { pingSnapshot.add("") }
                            displaySnapshot(pingSnapshot)
                        } else {
                            pingDotCount = 0
                            clearDisplayOnly()
                        }
                    } else if (isMicListening) {
                        displaySnapshot(currentSnapshot, force = true)
                    }
                    continue
                }

                if (line == null) {
                    // Timeout reached. Check if we need to scroll off or show the listening ping.
                    val (snapshot, isIdle) = synchronized(activeLines) {
                        if (activeLines.isEmpty() || activeLines.all { it.isBlank() }) {
                            activeLines.clear()
                            Pair(emptyList<String>(), true)
                        } else if (isMicListening) {
                            Pair(activeLines.toList(), false)
                        } else {
                            activeLines.add(" ")
                            while (activeLines.size > MAX_LINES) {
                                activeLines.removeAt(0)
                            }
                            Pair(activeLines.toList(), false)
                        }
                    }

                    if (isIdle) {
                        if (isMicListening) {
                            pingDotCount = (pingDotCount % 3) + 1
                            val pingSnapshot = mutableListOf(".".repeat(pingDotCount))
                            repeat(MAX_LINES - 1) { pingSnapshot.add("") }
                            displaySnapshot(pingSnapshot)
                        } else {
                            pingDotCount = 0
                            clearDisplayOnly()
                        }
                    } else {
                        displaySnapshot(snapshot, force = isMicListening)
                    }
                    continue
                }

                if (line.isBlank()) continue

                // Normal text arrived - reset ping state
                pingDotCount = 0

                val isBitmap = forceBitmapMode || isUnsupportedScript(line)

                if (isBitmap) {
                    // --- BITMAP MODE (Asian / Unsupported Scripts) ---
                    // Drain any pending queue items to jump straight to the newest phrase
                    var latestPhrase: String = line
                    while (true) {
                        val pending = lineQueue.tryReceive().getOrNull() ?: break
                        if (pending == WAKE_UP_SIGNAL) break
                        if (pending.isNotBlank()) {
                            latestPhrase = pending
                        }
                    }

                    // Show ONLY the current phrase formatted into at most 3 lines (no scrolling history)
                    synchronized(activeLines) {
                        activeLines.clear()
                    }

                    val formattedText = formatPhraseForBitmap(latestPhrase)
                    val bmp = G1BitmapRenderer.createTextBmp(formattedText)
                    g1DisplayBitmap(bmp, snapshotKey = listOf(formattedText))

                } else {
                    // --- NATIVE TEXT MODE (Latin Languages) ---
                    // Original teleprompter line-by-line scrolling history
                    val snapshot = synchronized(activeLines) {
                        activeLines.add(line)
                        while (activeLines.size > MAX_LINES) {
                            activeLines.removeAt(0)
                        }
                        activeLines.toList()
                    }

                    g1DisplayTextPage(snapshot)

                    // Steady teleprompter reading pace
                    delay(SCROLL_SPEED_MS)
                }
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

        lineQueue.trySend(WAKE_UP_SIGNAL)
        scope.launch(Dispatchers.Default) {
            g1DisplayTextPage(emptyList(), force = true)
        }    }

    fun enqueue(text: String) {
        val isBitmap = forceBitmapMode || isUnsupportedScript(text)
        if (isBitmap) {
            // For bitmap mode (Asian/unsupported scripts), send the phrase directly without splitting into teleprompter lines
            lineQueue.trySend(text)
        } else {
            // For Latin languages, use teleprompter line splitting
            val lines = splitIntoLines(text)
            lines.forEach {
                lineQueue.trySend(it)
            }
        }
    }

    fun clear() {
        synchronized(activeLines) {
            activeLines.clear()
        }

        while (lineQueue.tryReceive().isSuccess) { }

        clearDisplayOnly()
    }

    private suspend fun displaySnapshot(snapshot: List<String>, force: Boolean = false) {
        displayMutex.withLock {
            if (!force && snapshot == lastDisplayedSnapshot) return

            val g1 = connectedG1 ?: return

            Log.d("G1DisplayManager", "Hardware update triggered: $snapshot")

            val combinedText = snapshot.joinToString("\n")
            val useBitmap = forceBitmapMode || isUnsupportedScript(combinedText)

            val success = if (useBitmap) {
                val bmp = G1BitmapRenderer.createTextBmp(combinedText)
                g1.displayBitmap(bmp)
            } else {
                g1.displayTextPage(snapshot)
            }

            if (success) {
                lastDisplayedSnapshot = snapshot
            }
        }
    }

    private suspend fun g1DisplayTextPage(snapshot: List<String>, force: Boolean = false) {
        displayMutex.withLock {
            if (!force && snapshot == lastDisplayedSnapshot) return
            val g1 = connectedG1 ?: return
            Log.d("G1DisplayManager", "Native text page update: $snapshot")
            val success = g1.displayTextPage(snapshot)
            if (success) {
                lastDisplayedSnapshot = snapshot
            }
        }
    }

    private suspend fun g1DisplayBitmap(bmp: ByteArray, snapshotKey: List<String>, force: Boolean = false) {
        displayMutex.withLock {
            if (!force && snapshotKey == lastDisplayedSnapshot) return
            val g1 = connectedG1 ?: return
            Log.d("G1DisplayManager", "Bitmap update: $snapshotKey")
            val success = g1.displayBitmap(bmp)
            if (success) {
                lastDisplayedSnapshot = snapshotKey
            }
        }
    }

    private fun isUnsupportedScript(text: String): Boolean {
        for (i in 0 until text.length) {
            val codePoint = text.codePointAt(i)
            // Code points beyond Latin Extended-B (0x024F) are non-Latin complex scripts
            // (e.g. Thai, Arabic, Chinese, Japanese, Korean, Devanagari/Hindi, Hebrew, etc.)
            if (codePoint > 0x024F) {
                return true
            }
        }
        return false
    }

    private fun formatPhraseForBitmap(text: String): String {
        val words = text.replace(Regex("\\s+"), " ").trim().split(" ")
        if (words.isEmpty() || words.first().isEmpty()) return ""

        val lines = mutableListOf<String>()
        var currentLine = StringBuilder()

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 26f
        }
        val maxWidth = G1BitmapRenderer.G1_WIDTH.toFloat() - 32f

        for (word in words) {
            if (currentLine.isEmpty()) {
                currentLine.append(word)
            } else {
                val testLine = "$currentLine $word"
                val width = paint.measureText(testLine)

                if (width <= maxWidth) {
                    currentLine.append(" ").append(word)
                } else {
                    lines.add(currentLine.toString())
                    currentLine = StringBuilder(word)
                }
            }
        }

        if (currentLine.isNotEmpty()) {
            lines.add(currentLine.toString())
        }

        // Keep at most 3 lines for the phrase
        val phraseLines = if (lines.size > 3) lines.takeLast(3) else lines
        return phraseLines.joinToString("\n")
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

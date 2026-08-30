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
 * 1. Native Hardware Teleprompter (0x09) with Smooth Line-by-Line Scrolling:
 *    Splits stream text into lines (up to 33 chars), maintains a 4-line rolling buffer,
 *    and streams updates to the G1 teleprompter engine at a steady reading pace.
 *
 * 2. Unsupported / Complex Script Languages (Thai, Arabic, Chinese, Japanese, Korean, etc.) or Force Bitmap:
 *    Renders text directly into a 1-bit BMP image for maximum readability and low latency.
 */
class G1DisplayManager(private val scope: CoroutineScope) {
    private val lineQueue = Channel<String>(Channel.UNLIMITED)
    private val displayMutex = Mutex()

    @Volatile
    private var connectedG1: G1? = null

    private val activeLines = mutableListOf<String>()

    @Volatile
    private var isTeleprompterActive = false

    private var lastDisplayedText: String = ""

    @Volatile
    private var lastBitmapBytes: ByteArray? = null

    @Volatile
    private var lastBitmapKey: String = ""

    @Volatile
    private var isMicListening = false

    @Volatile
    var forceBitmapMode: Boolean = false

    init {
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                val currentBmp = lastBitmapBytes
                val currentKey = lastBitmapKey

                val line: String = if (currentBmp != null && currentKey.isNotEmpty() && !isTeleprompterActive) {
                    val received = withTimeoutOrNull(KEEP_ALIVE_INTERVAL_MS) {
                        lineQueue.receive()
                    }
                    if (received == null) {
                        // Timeout: no new text received for 5 seconds. Resend last bitmap to keep display alive.
                        if (lastBitmapBytes != null && lastBitmapKey.isNotEmpty() && lastDisplayedText.isNotEmpty()) {
                            g1DisplayBitmap(currentBmp, snapshotKey = currentKey, forceResend = true)
                        }
                        continue
                    }
                    received
                } else {
                    lineQueue.receive()
                }

                if (line == WAKE_UP_SIGNAL) continue
                if (line.isBlank()) continue

                val isBitmap = forceBitmapMode || isUnsupportedScript(line)

                if (isBitmap) {
                    // --- BITMAP MODE (Asian / Unsupported Scripts) ---
                    // Entire bitmap pipeline (drain -> render -> send -> reading delay -> settling gap)
                    // is locked under displayMutex to ensure only a single bitmap transmission pipeline is active across both lenses.
                    displayMutex.withLock {
                        // Post-Delay / Pre-Render Drain: Drain obsolete pending items from lineQueue
                        // immediately before generating and sending the new BMP so the glasses always show the latest text.
                        var latestPhrase: String = line
                        while (true) {
                            val pending = lineQueue.tryReceive().getOrNull() ?: break
                            if (pending == WAKE_UP_SIGNAL) break
                            if (pending.isNotBlank()) {
                                latestPhrase = pending
                            }
                        }

                        synchronized(activeLines) {
                            activeLines.clear()
                        }

                        val formattedText = formatPhraseForBitmap(latestPhrase)
                        val bmp = G1BitmapRenderer.createTextBmp(formattedText)
                        sendBitmapInternal(bmp, snapshotKey = formattedText)

                        // Dynamic delay based on text length to allow sufficient reading time for longer text
                        val displayDelayMs = calculateBitmapDisplayDelayMs(latestPhrase)
                        delay(displayDelayMs)

                        // Mandatory Settling Gap: Allow BLE radio and G1 display hardware to settle before next queue item
                        delay(BITMAP_SETTLING_GAP_MS)
                    }

                } else {
                    // --- NATIVE TELEPROMPTER MODE (0x09) WITH 4-LINE SCROLLING HISTORY ---
                    lastBitmapBytes = null
                    lastBitmapKey = ""

                    val snapshot = synchronized(activeLines) {
                        activeLines.add(line)
                        while (activeLines.size > MAX_LINES) {
                            activeLines.removeAt(0)
                        }
                        activeLines.toList()
                    }

                    val combinedText = snapshot.joinToString("\n")
                    g1DisplayTeleprompter(combinedText)

                    // Steady teleprompter reading pace delay
                    delay(SCROLL_SPEED_MS)
                }
            }
        }
    }

    fun setG1(g1: G1?) {
        connectedG1 = g1
        isTeleprompterActive = false
        lastDisplayedText = ""
        lastBitmapBytes = null
        lastBitmapKey = ""
    }

    fun setMicListening(isListening: Boolean) {
        if (isMicListening == isListening) return
        isMicListening = isListening
        lineQueue.trySend(WAKE_UP_SIGNAL)
    }

    fun enqueue(text: String) {
        if (text.isBlank()) return

        val isBitmap = forceBitmapMode || isUnsupportedScript(text)
        if (isBitmap) {
            lineQueue.trySend(text)
        } else {
            val lines = splitIntoLines(text)
            lines.forEach {
                lineQueue.trySend(it)
            }
        }
    }

    fun setTeleprompterPosition(position: Int) {
        scope.launch(Dispatchers.Default) {
            displayMutex.withLock {
                connectedG1?.setTeleprompterPosition(position)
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

    private suspend fun g1DisplayTeleprompter(text: String) {
        displayMutex.withLock {
            val g1 = connectedG1 ?: return
            if (text == lastDisplayedText) return

            if (!isTeleprompterActive) {
                Log.d("G1DisplayManager", "Hardware update: Native teleprompter init (0x09 0x01) -> $text")
                g1.initTeleprompter(text)
                g1.displayTextPage(listOf(text))
                isTeleprompterActive = true
                lastDisplayedText = text
            } else {
                Log.d("G1DisplayManager", "Hardware update: Native teleprompter update text (0x09 0x03) -> $text")
                g1.updateTeleprompterText(text)
                g1.displayTextPage(listOf(text))
                lastDisplayedText = text
            }
        }
    }

    private suspend fun sendBitmapInternal(bmp: ByteArray, snapshotKey: String, forceResend: Boolean = false) {
        if (!forceResend && snapshotKey == lastDisplayedText) return
        val g1 = connectedG1 ?: return
        Log.d("G1DisplayManager", "Bitmap update: $snapshotKey (forceResend=$forceResend)")
        val success = g1.displayBitmap(bmp)
        if (success) {
            if (isTeleprompterActive) {
                g1.exitTeleprompter()
                isTeleprompterActive = false
            }
            lastDisplayedText = snapshotKey
            lastBitmapBytes = bmp
            lastBitmapKey = snapshotKey
        }
    }

    private suspend fun g1DisplayBitmap(bmp: ByteArray, snapshotKey: String, forceResend: Boolean = false) {
        displayMutex.withLock {
            sendBitmapInternal(bmp, snapshotKey, forceResend)
        }
    }

    private fun isUnsupportedScript(text: String): Boolean {
        for (i in 0 until text.length) {
            val codePoint = text.codePointAt(i)
            if (codePoint > 0x024F) {
                return true
            }
        }
        return false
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

        val phraseLines = if (lines.size > 3) lines.takeLast(3) else lines
        return phraseLines.joinToString("\n")
    }

    private fun clearDisplayOnly() {
        scope.launch(Dispatchers.Default) {
            displayMutex.withLock {
                if (lastDisplayedText.isEmpty() && !isTeleprompterActive) return@withLock

                Log.d("G1DisplayManager", "Hardware update triggered: [CLEAR SCREEN / EXIT TELEPROMPTER]")
                if (isTeleprompterActive) {
                    connectedG1?.exitTeleprompter()
                    isTeleprompterActive = false
                }
                connectedG1?.stopDisplaying()
                lastDisplayedText = ""
                lastBitmapBytes = null
                lastBitmapKey = ""
            }
        }
    }

    /**
     * Calculates the display duration for Bitmap mode based on text length.
     * Ensures short text has a reasonable minimum display duration (800ms)
     * while longer text is given extra reading time (50ms per character),
     * capped at 5 seconds.
     */
    internal fun calculateBitmapDisplayDelayMs(text: String): Long {
        val charCount = text.trim().length
        val dynamicDelay = MIN_BITMAP_DISPLAY_TIME_MS + (charCount * MS_PER_CHAR)
        return dynamicDelay.coerceIn(MIN_BITMAP_DISPLAY_TIME_MS, MAX_BITMAP_DISPLAY_TIME_MS)
    }

    private companion object {
        private const val MAX_LINES = 4
        private const val MAX_CHARS_PER_LINE = 33
        private const val SCROLL_SPEED_MS = 800L
        private const val MIN_BITMAP_DISPLAY_TIME_MS = 800L
        private const val MS_PER_CHAR = 50L
        private const val MAX_BITMAP_DISPLAY_TIME_MS = 5000L
        private const val KEEP_ALIVE_INTERVAL_MS = 5000L
        private const val BITMAP_SETTLING_GAP_MS = 350L
        private const val WAKE_UP_SIGNAL = "\u0000" // Hidden internal signal to interrupt coroutine
    }
}
package com.jstar.g1companion.core

import android.graphics.Paint
import android.text.TextPaint
import android.util.Log
import com.jstar.g1companion.navigate.NavigationCue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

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
    enum class DisplayMode { LEGACY, NATIVE_TRANSLATE, NATIVE_TRANSCRIBE, NATIVE_AI, NATIVE_NAVIGATE, NATIVE_TELEPROMPT }

    @Volatile
    private var displayMode: DisplayMode = DisplayMode.LEGACY

    /** Timestamp of the most recent native mode start; used to ignore firmware's mode-entry 0xF5-00 echo. */
    @Volatile
    var lastNativeModeStartMs: Long = 0L
        private set

    private var nativeHeartbeatJob: Job? = null
    private var nativeRenderJob: Job? = null
    private var lastTopText: String = ""
    private var lastBottomText: String = ""
    // Reading-time hold: the HUD is blanked once the line has had time to be read, and the next
    // translation wakes it again. Without this the last page stays lit forever.
    private var translateHoldJob: Job? = null
    private var quietKeepAliveJob: Job? = null
    private var walkieReadJob: Job? = null
    /** Walkie Talkie keeps each translation on the lens much longer for reading while walking. */
    @Volatile private var walkieHold = false
    @Volatile private var translateBlanked: Boolean = false
    private var blankedWithBitmap: Boolean = false
    private var currentTranslateSourceLang: String = "en"
    @Volatile private var desiredTopText: String = ""
    @Volatile private var desiredBottomText: String = ""
    private var transcribeInitialized: Boolean = false
    private var lastTranscribePair: Pair<String, String>? = null
    private val pendingTranscribe = Channel<Pair<String, String>>(Channel.CONFLATED)
    private val pendingTranslations = Channel<Pair<String, Boolean>>(Channel.UNLIMITED)
    private var lastAIText: String = ""
    @Volatile private var aiLatestFullText: String = ""
    @Volatile private var aiResponseComplete: Boolean = false
    private var aiTeleprompterJob: Job? = null
    private var lastNavCue: NavigationCue? = null
    private val pendingNavCue = Channel<NavigationCue>(Channel.CONFLATED)
    private val pendingNavMap = Channel<ByteArray>(Channel.CONFLATED)
    private var navMapJob: Job? = null

    private data class TelepromptWindowUpdate(
        val windowText: String,
        val manual: Boolean,
        val progressPercent: Int
    )
    private var lastTelepromptWindowKey: String? = null
    private val pendingTelepromptWindow = Channel<TelepromptWindowUpdate>(Channel.CONFLATED)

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
    /** When false the Translate HUD shows only the translation and the language header. */
    var showOriginalText: Boolean = false

    @Volatile
    var readPaceMultiplier: Float = 1.0f // 0.5x = faster, 1.0x = balanced default, 2.0x = slower

    /**
     * AI Assistant teleprompter scroll speed multiplier:
     * 0.5f = half speed (slower), 1.0f = normal default, 2.0f = double speed (faster).
     * Applied live on every 80 ms tick of the AI teleprompter loop.
     */
    @Volatile
    var aiTeleprompterSpeed: Float = 1.0f

    @Volatile
    var maxCharsPerLine: Int = DEFAULT_CHARS_PER_LINE // Configurable HUD text width (18..50, default 33)

    private val queuedTranslateCount = AtomicInteger(0)
    @Volatile
    private var lastTranslateActivityMs: Long = 0L
    @Volatile
    private var currentTranslateTargetLang: String = "en"
    private val translateHudBuffer = TranslateHudBuffer(maxLines = 3, silenceResetMs = 4500L)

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

    /** True while Translate, Transcribe, AI, or Navigate owns the lens HUD. */
    fun isInNativeMode(): Boolean = displayMode != DisplayMode.LEGACY

    fun setG1(g1: G1?) {
        connectedG1 = g1
        if (g1 == null) return

        when (displayMode) {
            DisplayMode.LEGACY -> {
                val snapshot = synchronized(activeLines) { activeLines.toList() }
                if (snapshot.isNotEmpty()) {
                    scope.launch(Dispatchers.Default) {
                        displayMutex.withLock { lastDisplayedSnapshot = emptyList() }
                        displaySnapshot(snapshot)
                    }
                }
            }
            DisplayMode.NATIVE_TRANSLATE -> {
                // If the user tapped Engage just as the glasses finished connecting (or after a
                // reconnect), startNativeTranslateMode() missed the handshake because connectedG1
                // was null. Wake and initialise the native Translate session now.
                scope.launch(Dispatchers.Default) {
                    displayMutex.withLock {
                        if (displayMode == DisplayMode.NATIVE_TRANSLATE && connectedG1 === g1) {
                            g1.startNativeTranslate(
                                toG1LangCode(currentTranslateSourceLang),
                                toG1LangCode(currentTranslateTargetLang)
                            )
                            val text = lastBottomText.ifBlank {
                                "${currentTranslateSourceLang.uppercase()} -> ${currentTranslateTargetLang.uppercase()}"
                            }
                            g1.updateTranslateTop(formatForPane(text))
                            lastTranslateActivityMs = System.currentTimeMillis()
                        }
                    }
                }
            }
            DisplayMode.NATIVE_TRANSCRIBE -> {
                scope.launch(Dispatchers.Default) {
                    displayMutex.withLock {
                        if (displayMode == DisplayMode.NATIVE_TRANSCRIBE && connectedG1 === g1) {
                            g1.startNativeTranscribe()
                        }
                    }
                }
            }
            DisplayMode.NATIVE_AI -> {
                scope.launch(Dispatchers.Default) {
                    displayMutex.withLock {
                        if (displayMode == DisplayMode.NATIVE_AI && connectedG1 === g1) {
                            g1.startNativeEvenAI()
                        }
                    }
                }
            }
            DisplayMode.NATIVE_NAVIGATE -> Unit
            DisplayMode.NATIVE_TELEPROMPT -> Unit
        }
    }

    /**
     * Cancels every per-mode job. Each `startNative*Mode()` used to cancel only the two or three
     * jobs it knew about, so switching modes leaked the previous mode's readers and keep-alives.
     */
    private fun cancelAllModeJobs() {
        nativeHeartbeatJob?.cancel()
        nativeHeartbeatJob = null
        nativeRenderJob?.cancel()
        nativeRenderJob = null
        translateHoldJob?.cancel()
        translateHoldJob = null
        walkieReadJob?.cancel()
        walkieReadJob = null
        quietKeepAliveJob?.cancel()
        quietKeepAliveJob = null
        navMapJob?.cancel()
        navMapJob = null
        aiTeleprompterJob?.cancel()
        aiTeleprompterJob = null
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

        // Native Translate & Transcribe manage their own active display & heartbeat
        if (displayMode != DisplayMode.LEGACY) return

        lineQueue.trySend(WAKE_UP_SIGNAL)
        scope.launch(Dispatchers.Default) {
            g1DisplayTextPage(emptyList(), force = true)
        }
    }

    // =============================================================================================
    // VERIFIED FW 1.6.6 NATIVE MODES (SPLIT-PANE TRANSLATE & PARTIAL TRANSCRIBE)
    // =============================================================================================

    private fun toG1LangCode(lang: String): Int = when (lang.lowercase().take(2)) {
        "en" -> 0x02
        "ja", "jp" -> 0x03
        "de" -> 0x06
        else -> 0x02
    }

    suspend fun startNativeTranslateMode(srcLang: String, dstLang: String) {
        walkieHold = false
        cancelAllModeJobs()
        lastNativeModeStartMs = System.currentTimeMillis()
        displayMode = DisplayMode.NATIVE_TRANSLATE
        currentTranslateTargetLang = dstLang
        currentTranslateSourceLang = srcLang
        translateBlanked = false
        blankedWithBitmap = false
        lastTopText = ""
        lastBottomText = ""
        desiredTopText = ""
        desiredBottomText = ""
        queuedTranslateCount.set(0)
        translateHudBuffer.clear()
        lastTranslateActivityMs = System.currentTimeMillis()
        while (pendingTranslations.tryReceive().isSuccess) {}

        // Await mode handshake BEFORE returning so caller can safely enable mic (0x0E 01) afterwards
        displayMutex.withLock {
            val g1 = connectedG1 ?: return@withLock
            g1.startNativeTranslate(toG1LangCode(srcLang), toG1LangCode(dstLang))
            g1.updateTranslateTop("${srcLang.uppercase()} -> ${dstLang.uppercase()}")
        }

        // Keepalive job: prevents G1 glasses from auto-sleeping Translate UI during quiet stretches
        nativeHeartbeatJob = scope.launch(Dispatchers.Default) {
            while (isActive && displayMode == DisplayMode.NATIVE_TRANSLATE) {
                delay(12_000L)
                if (displayMode == DisplayMode.NATIVE_TRANSLATE &&
                    !translateBlanked &&
                    System.currentTimeMillis() - lastTranslateActivityMs >= 11_000L
                ) {
                    displayMutex.withLock {
                        if (displayMode == DisplayMode.NATIVE_TRANSLATE) {
                            val g1 = connectedG1 ?: return@withLock
                            val textToKeep = lastBottomText.ifBlank { "${srcLang.uppercase()} -> ${dstLang.uppercase()}" }
                            if (!forceBitmapMode && !isUnsupportedScript(textToKeep)) {
                                g1.updateTranslateTop(formatForPane(textToKeep))
                                lastTranslateActivityMs = System.currentTimeMillis()
                            }
                        }
                    }
                }
            }
        }

        nativeRenderJob = scope.launch(Dispatchers.Default) {
            // FIFO reading-pace queue with smart catch-up so translations flow smoothly without falling behind
            for ((rawPhrase, isSpeakerChange) in pendingTranslations) {
                queuedTranslateCount.updateAndGet { if (it > 0) it - 1 else 0 }
                if (displayMode != DisplayMode.NATIVE_TRANSLATE) break
                val normalized = normalizePunctuation(rawPhrase)
                val phrase = if (isLatinTargetLang(currentTranslateTargetLang)) {
                    stripUnsupportedG1Chars(normalized)
                } else {
                    normalized
                }
                if (phrase.isEmpty() || (!isSpeakerChange && phrase == lastBottomText)) continue

                var appendedToPage = false
                val displayed = displayMutex.withLock {
                    if (displayMode != DisplayMode.NATIVE_TRANSLATE) return@withLock false
                    val g1 = connectedG1 ?: return@withLock false

                    if (translateBlanked) {
                        // Blanked after its hold expired. Wake the session without the full
                        // re-init: the glasses mic rides the same BLE session and a hard reset
                        // there freezes live audio.
                        g1.resumeNativeTranslate(
                            toG1LangCode(currentTranslateSourceLang),
                            toG1LangCode(currentTranslateTargetLang)
                        )
                        translateBlanked = false
                        quietKeepAliveJob?.cancel()
                        quietKeepAliveJob = null
                        lastBottomText = ""
                    }

                    if (forceBitmapMode || isUnsupportedScript(phrase)) {
                        translateHudBuffer.clear()
                        val displayPhrase = if (isSpeakerChange) ">> $phrase" else phrase
                        val formatted = formatPhraseForBitmap(displayPhrase)
                        val bmp = G1BitmapRenderer.createTextBmp(formatted)
                        if (g1.displayBitmap(bmp)) {
                            lastBottomText = displayPhrase
                            lastTranslateActivityMs = System.currentTimeMillis()
                            true
                        } else false
                    } else {
                        val hudUpdate = translateHudBuffer.push(
                            newPhrase = phrase,
                            maxCharsPerLine = maxCharsPerLine,
                            forceNewPage = isSpeakerChange,
                            prefixOnNewPage = if (isSpeakerChange) ">> " else ""
                        )
                        appendedToPage = hudUpdate.appended
                        if (g1.updateTranslateTop(hudUpdate.textToDisplay)) {
                            lastBottomText = hudUpdate.textToDisplay
                            lastTranslateActivityMs = System.currentTimeMillis()
                            true
                        } else false
                    }
                }

                if (displayed) {
                    // Keep the line up only as long as it takes to read it, then blank the panes.
                    if (ENABLE_HUD_BLANKING) scheduleTranslateBlank(lastBottomText)
                    val baseMs = if (appendedToPage) {
                        (700L + phrase.length * 24L).coerceIn(850L, 2600L)
                    } else {
                        (750L + phrase.length * 22L).coerceIn(900L, 3000L)
                    }
                    val backlog = queuedTranslateCount.get()
                    val catchUpScale = when {
                        backlog >= 4 -> 0.50f
                        backlog >= 2 -> 0.70f
                        else -> 1.0f
                    }
                    val waitMs = (baseMs * readPaceMultiplier * catchUpScale).toLong().coerceIn(550L, 5000L)
                    delay(waitMs)
                }
            }
        }
    }

    /**
     * Walkie Talkie: show one utterance on the glasses, switching the native translate direction
     * when the speaker changes so ThaiÃƒÂ¢Ã¢â‚¬Â Ã¢â‚¬â„¢English and EnglishÃƒÂ¢Ã¢â‚¬Â Ã¢â‚¬â„¢Thai both render (Thai uses the bitmap
     * path in native translate mode).
     */
    suspend fun showWalkieTranslation(srcLang: String, dstLang: String, text: String) {
        walkieHold = true
        if (displayMode != DisplayMode.NATIVE_TRANSLATE ||
            currentTranslateSourceLang != srcLang ||
            currentTranslateTargetLang != dstLang
        ) {
            startNativeTranslateMode(srcLang, dstLang)
            walkieHold = true
        }
        walkieReadJob?.cancel()
        val chunks = splitForReading(text)
        walkieReadJob = scope.launch(Dispatchers.Default) {
            chunks.forEachIndexed { index, chunk ->
                updateTranslateResult(chunk, isSpeakerChange = index == 0)
                if (index != chunks.lastIndex) {
                    delay(1_800L + chunk.length * 45L)
                }
            }
        }
    }

    /** Long translations are paged like a teleprompter so each screen is readable while walking. */
    private fun splitForReading(text: String, maxChars: Int = 72): List<String> {
        val normalized = text.replace(Regex("\\s+"), " ").trim()
        if (normalized.length <= maxChars) return listOf(normalized)
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var wordStart = 0
        while (wordStart < normalized.length) {
            var wordEnd = normalized.indexOf(' ', wordStart)
            if (wordEnd < 0) wordEnd = normalized.length
            val word = normalized.substring(wordStart, wordEnd)
            if (current.isNotEmpty() && current.length + 1 + word.length > maxChars) {
                out.add(current.toString())
                current.clear()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(word)
            wordStart = wordEnd + 1
        }
        if (current.isNotEmpty()) out.add(current.toString())
        return out.ifEmpty { listOf(normalized) }
    }

    fun setWalkieMode(enabled: Boolean) {
        walkieHold = enabled
    }

    fun updateTranslateOriginal(text: String) {
        if (!showOriginalText) return
        val cleaned = normalizePunctuation(text)
        if (cleaned.isEmpty() || cleaned == desiredTopText) return
        if (forceBitmapMode || isUnsupportedScript(cleaned)) return
        desiredTopText = cleaned
    }

    fun updateTranslateResult(text: String, isSpeakerChange: Boolean = false) {
        val normalized = normalizePunctuation(text)
        val cleaned = if (isLatinTargetLang(currentTranslateTargetLang)) {
            stripUnsupportedG1Chars(normalized)
        } else {
            normalized
        }
        if (cleaned.isEmpty() || (!isSpeakerChange && cleaned == desiredBottomText)) return
        desiredBottomText = cleaned
        queuedTranslateCount.incrementAndGet()
        pendingTranslations.trySend(cleaned to isSpeakerChange)
    }

    /**
     * Arms the blank-after-read timer for whatever is currently on the HUD. Re-armed on every new
     * line, so a busy conversation never blanks mid-thought.
     */
    private fun scheduleTranslateBlank(displayedText: String) {
        translateHoldJob?.cancel()
        val baseHold = TranslateHoldPolicy.holdMsFor(
            displayedText = displayedText,
            readPaceMultiplier = readPaceMultiplier,
            complexScript = forceBitmapMode || isUnsupportedScript(displayedText)
        )
        // Walkie translation is read while moving; keep it up for at least 15 s or 3x the normal
        // reading time, so a quiet stretch does not blank the lens mid-conversation.
        val holdMs = if (walkieHold) {
            (baseHold * 3).toLong().coerceAtLeast(15_000L)
        } else {
            baseHold
        }
        translateHoldJob = scope.launch(Dispatchers.Default) {
            delay(holdMs)
            blankTranslateHud()
        }
    }

    /**
     * Clears the panes so the display goes dark (pixels off) once the line has been readable for
     * its full hold. The next translation re-enters translate mode and wakes it again.
     */
    private suspend fun blankTranslateHud() {
        displayMutex.withLock {
            if (displayMode != DisplayMode.NATIVE_TRANSLATE) return@withLock
            if (translateBlanked) return@withLock
            // A newer translation is queued or being drawn: leave the page, it re-arms the timer.
            if (queuedTranslateCount.get() > 0) return@withLock
            val g1 = connectedG1 ?: return@withLock

            val wasBitmap = forceBitmapMode || isUnsupportedScript(lastBottomText)
            val ok = if (wasBitmap) {
                // An empty black 1-bit frame is pixels-off, identical to an empty text pane.
                g1.displayBitmap(G1BitmapRenderer.createTextBmp(""))
            } else {
                g1.updateTranslatePair("", "")
            }
            if (!ok) return@withLock

            translateBlanked = true
            blankedWithBitmap = wasBitmap
            lastTopText = ""
            lastBottomText = ""
            desiredTopText = ""
            desiredBottomText = ""
            translateHudBuffer.clear()
            startQuietKeepAlive()
            Log.d("G1DisplayManager", "Translate HUD blanked after read hold")
        }
    }

    /**
     * Keeps proving the glasses session is alive while the HUD is blank.
     *
     * The glasses microphone rides the same BLE session as the display, so simply stopping all
     * traffic let the session sleep and froze live audio ~10 s after the last translation. Empty
     * panes keep the link warm with the pixels off, which is the whole point of blanking.
     */
    private fun startQuietKeepAlive() {
        quietKeepAliveJob?.cancel()
        quietKeepAliveJob = scope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(BLANK_KEEP_ALIVE_INTERVAL_MS)
                if (displayMode != DisplayMode.NATIVE_TRANSLATE || !translateBlanked) break
                displayMutex.withLock {
                    if (displayMode != DisplayMode.NATIVE_TRANSLATE || !translateBlanked) return@withLock
                    val g1 = connectedG1 ?: return@withLock
                    if (blankedWithBitmap) {
                        g1.displayBitmap(G1BitmapRenderer.createTextBmp(""))
                    } else {
                        g1.updateTranslatePair("", "")
                    }
                    lastTranslateActivityMs = System.currentTimeMillis()
                }
            }
        }
    }

    suspend fun startNativeTranscribeMode() {
        cancelAllModeJobs()
        lastNativeModeStartMs = System.currentTimeMillis()
        displayMode = DisplayMode.NATIVE_TRANSCRIBE
        transcribeInitialized = false
        lastTranscribePair = null
        while (pendingTranscribe.tryReceive().isSuccess) {}

        // Await mode handshake BEFORE returning so caller can safely enable mic (0x0E 01) afterwards
        displayMutex.withLock {
            val g1 = connectedG1 ?: return@withLock
            g1.startNativeTranscribe()
            g1.updateTranscribeBoth("Listening...\n \n", " \n \n", isFirstFrame = true)
            transcribeInitialized = true
        }

        nativeRenderJob = scope.launch(Dispatchers.Default) {
            // Conflated sentence-stream render loop: displays only the active sentence starting
            // cleanly on Row 1, wiping previous sentences once a new sentence begins instead of
            // shuffling history lines around.
            for ((_, rawSentence) in pendingTranscribe) {
                if (displayMode != DisplayMode.NATIVE_TRANSCRIBE) break
                displayMutex.withLock {
                    val g1 = connectedG1 ?: return@withLock
                    val activeSentence = TranscribeSentenceFormatter.extractActiveSentence(rawSentence)
                    if (activeSentence.isEmpty()) return@withLock
                    if (forceBitmapMode || isUnsupportedScript(activeSentence)) {
                        val formatted = formatPhraseForBitmap(activeSentence)
                        val bmp = G1BitmapRenderer.createTextBmp(formatted)
                        g1.displayBitmap(bmp)
                        return@withLock
                    }
                    if (displayMode != DisplayMode.NATIVE_TRANSCRIBE) return@withLock

                    val lines = splitIntoLines(activeSentence)
                    val pair = TranscribeSentenceFormatter.formatFourLineParts(lines)
                    if (pair == lastTranscribePair) return@withLock

                    val ok = g1.updateTranscribeBoth(pair.first, pair.second, isFirstFrame = !transcribeInitialized)
                    if (ok) {
                        lastTranscribePair = pair
                        transcribeInitialized = true
                    }
                }
            }
        }
        // 5-second 0x53 Transcribe heartbeat (matching official FW 1.6.6 app)
        nativeHeartbeatJob = scope.launch(Dispatchers.Default) {
            while (isActive && displayMode == DisplayMode.NATIVE_TRANSCRIBE) {
                delay(5000L)
                displayMutex.withLock {
                    if (displayMode == DisplayMode.NATIVE_TRANSCRIBE) {
                        connectedG1?.sendTranscribeHeartbeat()
                    }
                }
            }
        }
    }

    fun updateTranscribeLive(historyText: String, liveTail: String) {
        val tail = normalizePunctuation(liveTail)
        if (tail.isEmpty()) return
        pendingTranscribe.trySend(Pair(normalizePunctuation(historyText), tail))
    }

    /** Clears the glasses transcribe display back to a fresh listening line. */
    fun clearTranscribeDisplay() {
        if (displayMode != DisplayMode.NATIVE_TRANSCRIBE) return
        lastTranscribePair = null
        pendingTranscribe.trySend(Pair("", "Listening..."))
    }

    suspend fun startNativeAIMode() {
        cancelAllModeJobs()
        lastNativeModeStartMs = System.currentTimeMillis()
        displayMode = DisplayMode.NATIVE_AI
        lastAIText = ""
        aiLatestFullText = ""
        aiResponseComplete = false

        displayMutex.withLock {
            val g1 = connectedG1 ?: return@withLock
            g1.startNativeEvenAI()
            g1.initEvenAIDisplay()
            g1.streamEvenAIText("AI Listening...")
            lastAIText = "AI Listening..."
        }

        // 5-second 0x55 Even AI heartbeat so multi-turn chat stays open indefinitely
        nativeHeartbeatJob = scope.launch(Dispatchers.Default) {
            while (isActive && displayMode == DisplayMode.NATIVE_AI) {
                delay(5000L)
                displayMutex.withLock {
                    if (displayMode == DisplayMode.NATIVE_AI) {
                        connectedG1?.sendEvenAIHeartbeat()
                    }
                }
            }
        }
    }

    fun setAIListening() {
        aiTeleprompterJob?.cancel()
        aiTeleprompterJob = null
        aiLatestFullText = ""
        aiResponseComplete = false
        scope.launch(Dispatchers.Default) {
            displayMutex.withLock {
                if (displayMode == DisplayMode.NATIVE_AI) {
                    val g1 = connectedG1 ?: return@withLock
                    if (lastAIText != "AI Listening...") {
                        g1.initEvenAIDisplay()
                        g1.streamEvenAIText("AI Listening...")
                        lastAIText = "AI Listening..."
                    }
                }
            }
        }
    }

    fun setAIThinking() {
        aiTeleprompterJob?.cancel()
        aiTeleprompterJob = null
        scope.launch(Dispatchers.Default) {
            displayMutex.withLock {
                if (displayMode == DisplayMode.NATIVE_AI) {
                    val g1 = connectedG1 ?: return@withLock
                    g1.setEvenAIThinking()
                    g1.initEvenAIDisplay()
                    g1.streamEvenAIText("Thinking...")
                    lastAIText = "Thinking..."
                }
            }
        }
    }

    /**
     * Starts the AI teleprompter.
     *
     * @param keepText when true the caller has already set [aiLatestFullText] and wants it rendered;
     *   the default clears it (the "AI Listening..." style reset).
     */
    fun initAIDisplay(keepText: Boolean = false) {
        aiTeleprompterJob?.cancel()
        if (!keepText) {
            aiLatestFullText = ""
        }
        aiResponseComplete = false
        aiTeleprompterJob = scope.launch(Dispatchers.Default) {
            displayMutex.withLock {
                if (displayMode == DisplayMode.NATIVE_AI) {
                    lastAIText = ""
                    connectedG1?.initEvenAIDisplay()
                }
            }

            // Smooth teleprompter roller:
            // 1. Streams the first 4 lines live as words arrive (28 chars/line so firmware never wraps/clips).
            // 2. Holds the initial 4-line window briefly so you read Line 1, then rolls 1 line at a time
            //    at natural reading speed (~850ms/line at 1.0x, adjustable via HUD Reading Pace in Settings).
            val pageSize = 4
            var startLine = 0
            var windowFirstShownMs = 0L
            var lastShownWindow = ""
            var lastBleWriteMs = 0L
            val minStreamIntervalMs = 350L

            while (isActive && displayMode == DisplayMode.NATIVE_AI) {
                val full = aiLatestFullText
                val done = aiResponseComplete

                if (full.isEmpty()) {
                    if (done) break
                    delay(80L)
                    continue
                }

                val isBitmap = forceBitmapMode || isUnsupportedScript(full)
                val lines = splitIntoLines(full, maxChars = maxCharsPerLine)
                val endLine = (startLine + pageSize).coerceAtMost(lines.size)
                val windowText = lines.subList(startLine, endLine).joinToString("\n")
                val hasMoreLines = lines.size > startLine + pageSize

                val nowMs = System.currentTimeMillis()
                val readyForBle = done || (nowMs - lastBleWriteMs >= minStreamIntervalMs)
                if (windowText.isNotEmpty() && windowText != lastShownWindow && readyForBle) {
                    val sent = displayMutex.withLock {
                        if (displayMode != DisplayMode.NATIVE_AI) return@withLock false
                        val g1 = connectedG1 ?: return@withLock false
                        if (isBitmap) {
                            val bmp = G1BitmapRenderer.createTextBmp(windowText)
                            g1.displayBitmap(bmp)
                        } else {
                            g1.streamEvenAIText(windowText)
                        }
                    }
                    if (sent) {
                        lastBleWriteMs = System.currentTimeMillis()
                        if (windowFirstShownMs == 0L) {
                            windowFirstShownMs = lastBleWriteMs
                        }
                        lastShownWindow = windowText
                        lastAIText = windowText
                    }
                }

                if (hasMoreLines) {
                    // Initial 4-line hold is slightly longer (~1.5s) so you read line 1;
                    // subsequent 1-line rolls advance briskly (~800ms/line) like a real teleprompter.
                    val topLineLen = lines[startLine].length
                    val baseHoldMs = if (startLine == 0) {
                        1500L
                    } else {
                        (380L + topLineLen * 18L).coerceIn(600L, 1050L)
                    }
                    val targetHoldMs = computeAiHoldMs(
                        baseHoldMs = baseHoldMs,
                        aiSpeed = aiTeleprompterSpeed,
                        readPaceMultiplier = readPaceMultiplier
                    )
                    val elapsed = System.currentTimeMillis() - windowFirstShownMs
                    if (windowFirstShownMs > 0L && elapsed >= targetHoldMs) {
                        startLine += 1
                        windowFirstShownMs = 0L
                        lastShownWindow = ""
                        delay(120L)
                    } else {
                        delay(120L)
                    }
                } else if (done) {
                    // Final 4 lines are shown ÃƒÂ¢Ã¢â€šÂ¬Ã¢â‚¬Â leave them on screen so user can finish reading
                    break
                } else {
                    // Still streaming into the current 4-line window; pace BLE so L/R eyes stay synced
                    delay(200L)
                }
            }
        }
    }

    fun streamAIResponse(text: String, isFinal: Boolean = false) {
        if (displayMode != DisplayMode.NATIVE_AI) return
        val cleaned = normalizePunctuation(text)
        if (cleaned.isNotEmpty()) {
            aiLatestFullText = cleaned
        }
        if (isFinal) {
            aiResponseComplete = true
        }
        // If setAIThinking() (or a prior completed turn) stopped the teleprompter roller,
        // re-arm it with keepText=true so the answer always renders on the glasses.
        if (cleaned.isNotEmpty() && aiTeleprompterJob?.isActive != true) {
            initAIDisplay(keepText = true)
            if (isFinal) aiResponseComplete = true
        }
    }

/**
     * Shows a finished answer on the lenses.
     *
     * The teleprompter job exits once a response is complete, so this sets the text first and then
     * arms a roller that keeps it (`keepText = true`) - calling initAIDisplay() afterwards without
     * that flag wipes the very text it is meant to display.
     */
    fun showAIAnswer(text: String) {
        if (displayMode != DisplayMode.NATIVE_AI) return
        aiLatestFullText = normalizePunctuation(text)
        aiResponseComplete = true
        initAIDisplay(keepText = true)
        aiLatestFullText = normalizePunctuation(text)
        aiResponseComplete = true
    }

    suspend fun startNativeNavigateMode() {
        cancelAllModeJobs()
        lastNativeModeStartMs = System.currentTimeMillis()
        displayMode = DisplayMode.NATIVE_NAVIGATE
        lastNavCue = null
        while (pendingNavCue.tryReceive().isSuccess) {}
        while (pendingNavMap.tryReceive().isSuccess) {}

        displayMutex.withLock {
            val g1 = connectedG1 ?: return@withLock
            g1.startNativeNavigate()
        }

        nativeRenderJob = scope.launch(Dispatchers.Default) {
            for (cue in pendingNavCue) {
                if (displayMode != DisplayMode.NATIVE_NAVIGATE) break
                if (cue == lastNavCue) continue
                displayMutex.withLock {
                    if (displayMode != DisplayMode.NATIVE_NAVIGATE) return@withLock
                    val g1 = connectedG1 ?: return@withLock
                    val cleanStreet = normalizePunctuation(cue.streetName)
                    val ok = g1.updateNavigateTurnInfo(
                        turnIcon = cue.turnIcon,
                        distanceValue = cue.distanceValue,
                        distanceUnit = cue.distanceUnit,
                        etaText = normalizePunctuation(cue.etaText),
                        remainingText = normalizePunctuation(cue.remainingDistanceText),
                        streetName = cleanStreet
                    )
                    if (ok) {
                        lastNavCue = cue
                    }
                }
            }
        }

        // Conflated mini-map streamer: never drops the final heading after a turn,
        // sends as fast as BLE finishes (~350-500ms) with a brief 100ms breather.
        navMapJob = scope.launch(Dispatchers.Default) {
            for (rleBytes in pendingNavMap) {
                if (displayMode != DisplayMode.NATIVE_NAVIGATE) break
                displayMutex.withLock {
                    if (displayMode == DisplayMode.NATIVE_NAVIGATE) {
                        connectedG1?.sendNavigateMiniMap(rleBytes)
                    }
                }
                delay(250L)
            }
        }

        // 1-second Right-stem 0x0A sub=0x04 Navigate heartbeat (matching official FW 1.6.6 app)
        nativeHeartbeatJob = scope.launch(Dispatchers.Default) {
            while (isActive && displayMode == DisplayMode.NATIVE_NAVIGATE) {
                delay(1000L)
                displayMutex.withLock {
                    if (displayMode == DisplayMode.NATIVE_NAVIGATE) {
                        connectedG1?.sendNavigateHeartbeat()
                    }
                }
            }
        }
    }

    fun updateNavigateTurn(cue: NavigationCue) {
        if (displayMode != DisplayMode.NATIVE_NAVIGATE) return
        pendingNavCue.trySend(cue)
    }

    fun updateNavigateMiniMap(rleBytes: ByteArray) {
        if (displayMode != DisplayMode.NATIVE_NAVIGATE || rleBytes.isEmpty()) return
        pendingNavMap.trySend(rleBytes)
    }

    fun updateNavigateOverview(overviewBytes: ByteArray) {
        if (displayMode != DisplayMode.NATIVE_NAVIGATE || overviewBytes.size != 16592) return
        scope.launch(Dispatchers.Default) {
            displayMutex.withLock {
                if (displayMode == DisplayMode.NATIVE_NAVIGATE) {
                    connectedG1?.sendNavigateOverview(overviewBytes)
                }
            }
        }
    }

    fun isNavigateModeActive(): Boolean = displayMode == DisplayMode.NATIVE_NAVIGATE

    fun isTelepromptModeActive(): Boolean = displayMode == DisplayMode.NATIVE_TELEPROMPT

    /**
     * Enters native FW 1.6.6 Teleprompt (`0x09 / 0x24 / 0x25`) under [displayMutex], launches a
     * conflated latest-only window streamer with a minimum BLE pacing floor (so fast manual drags
     * skip intermediate frames instead of overloading the glasses), and starts the 2-second
     * Right-stem `0x25 04` keep-alive heartbeat matching the official Even app.
     */
    suspend fun startNativeTelepromptMode(
        windowText: String,
        mode: TeleprompterModeWire,
        progressPercent: Int
    ): Boolean {
        lastNativeModeStartMs = System.currentTimeMillis()
        displayMode = DisplayMode.NATIVE_TELEPROMPT
        cancelAllModeJobs()
        while (pendingTelepromptWindow.tryReceive().isSuccess) {}
        lastTelepromptWindowKey = "$windowText|$progressPercent"

        val ok = displayMutex.withLock {
            if (displayMode != DisplayMode.NATIVE_TELEPROMPT) return@withLock false
            val g1 = connectedG1 ?: return@withLock false
            g1.startNativeTeleprompt(windowText, mode, progressPercent)
        }

        // Conflated, never-cancelled-mid-flight window streamer with top-speed BLE pacing cap
        nativeRenderJob = scope.launch(Dispatchers.Default) {
            for (update in pendingTelepromptWindow) {
                if (displayMode != DisplayMode.NATIVE_TELEPROMPT) break
                val key = "${update.windowText}|${update.progressPercent}"
                if (key == lastTelepromptWindowKey) continue
                val sent = displayMutex.withLock {
                    if (displayMode != DisplayMode.NATIVE_TELEPROMPT) return@withLock false
                    connectedG1?.updateNativeTeleprompt(
                        windowText = update.windowText,
                        manual = update.manual,
                        progressPercent = update.progressPercent
                    ) ?: false
                }
                if (sent) {
                    lastTelepromptWindowKey = key
                }
                // Hard top-speed floor: never overload the G1 BLE + render pipeline on rapid scrolls
                delay(MIN_TELEPROMPT_UPDATE_INTERVAL_MS)
            }
        }

        nativeHeartbeatJob = scope.launch(Dispatchers.Default) {
            while (isActive && displayMode == DisplayMode.NATIVE_TELEPROMPT) {
                delay(2_000L)
                displayMutex.withLock {
                    if (displayMode == DisplayMode.NATIVE_TELEPROMPT) {
                        connectedG1?.sendTeleprompterHeartbeat()
                    }
                }
            }
        }
        return ok
    }

    /**
     * Queues the latest Teleprompt window into a conflated slot. Any intermediate updates arriving
     * while the previous BLE transfer + pacing window are still active are automatically skipped
     * so only the newest settled frame is transmitted, preventing BLE buffer/firmware crashes.
     */
    fun enqueueNativeTelepromptWindow(
        windowText: String,
        manual: Boolean,
        progressPercent: Int
    ) {
        if (displayMode != DisplayMode.NATIVE_TELEPROMPT) return
        pendingTelepromptWindow.trySend(
            TelepromptWindowUpdate(
                windowText = windowText,
                manual = manual,
                progressPercent = progressPercent
            )
        )
    }

    suspend fun updateNativeTelepromptWindow(
        windowText: String,
        manual: Boolean,
        progressPercent: Int
    ): Boolean {
        if (displayMode != DisplayMode.NATIVE_TELEPROMPT) return false
        enqueueNativeTelepromptWindow(windowText, manual, progressPercent)
        return true
    }

    suspend fun setNativeTelepromptPaused(paused: Boolean): Boolean {
        if (displayMode != DisplayMode.NATIVE_TELEPROMPT) return false
        return displayMutex.withLock {
            if (displayMode != DisplayMode.NATIVE_TELEPROMPT) return@withLock false
            connectedG1?.setTeleprompterPaused(paused) ?: false
        }
    }

    suspend fun stopNativeTelepromptMode() {
        val wasTeleprompt = displayMode == DisplayMode.NATIVE_TELEPROMPT
        if (wasTeleprompt) {
            displayMode = DisplayMode.LEGACY
            cancelAllModeJobs()
            while (pendingTelepromptWindow.tryReceive().isSuccess) {}
            lastTelepromptWindowKey = null
        }
        displayMutex.withLock {
            if (wasTeleprompt && displayMode == DisplayMode.LEGACY) {
                connectedG1?.stopNativeTeleprompt()
                lastDisplayedSnapshot = emptyList()
            }
        }
    }

    fun stopNativeMode() {
        val prevMode = displayMode
        displayMode = DisplayMode.LEGACY
        cancelAllModeJobs()
        translateBlanked = false
        aiLatestFullText = ""
        aiResponseComplete = false
        lastNavCue = null
        lastTelepromptWindowKey = null
        while (pendingTelepromptWindow.tryReceive().isSuccess) {}
        lastTopText = ""
        lastBottomText = ""
        lastAIText = ""
        transcribeInitialized = false
        lastTranscribePair = null
        scope.launch(Dispatchers.Default) {
            displayMutex.withLock {
                // A startNative*Mode() may have re-armed a mode while this teardown was queued; the
                // exit packet would then kill the lens the user just switched to.
                if (displayMode != DisplayMode.LEGACY) return@withLock
                val g1 = connectedG1 ?: return@withLock
                when (prevMode) {
                    DisplayMode.NATIVE_TRANSLATE -> g1.stopNativeTranslate()
                    DisplayMode.NATIVE_TRANSCRIBE -> g1.stopNativeTranscribe()
                    DisplayMode.NATIVE_AI -> g1.stopNativeEvenAI()
                    DisplayMode.NATIVE_NAVIGATE -> g1.stopNativeNavigate()
                    DisplayMode.NATIVE_TELEPROMPT -> g1.stopNativeTeleprompt()
                    DisplayMode.LEGACY -> g1.stopDisplaying()
                }
                lastDisplayedSnapshot = emptyList()
            }
        }
    }

    private fun formatForPane(text: String, maxLines: Int = 3): String {
        val lines = splitIntoLines(text)
        val trimmed = if (lines.size > maxLines) lines.takeLast(maxLines) else lines
        return trimmed.joinToString("\n")
    }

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

    private fun normalizePunctuation(text: String): String {
        return text
            .replace('\u2018', '\'')
            .replace('\u2019', '\'')
            .replace('\u201C', '"')
            .replace('\u201D', '"')
            .replace('\u2013', '-')
            .replace('\u2014', '-')
            .replace("\u2026", "...")
            .replace('\u00A0', ' ')
            .trim()
    }

    private fun isLatinTargetLang(langCode: String): Boolean {
        val base = langCode.trim().lowercase().substringBefore('-').take(2)
        return base in setOf(
            "en", "es", "fr", "de", "it", "pt", "nl", "sv", "no", "da",
            "fi", "pl", "cs", "ro", "hu", "tr", "id", "ms", "tl", "vi"
        )
    }

    /**
     * Strips any non-Latin / unsupported G1 font characters (e.g. stray Thai, CJK, Arabic, emojis)
     * so Latin-target translations never accidentally trigger 1-bit BMP backup mode on the glasses.
     */
    private fun stripUnsupportedG1Chars(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (cp in 0x20..0x024F || cp == '\n'.code) {
                sb.appendCodePoint(cp)
            }
        }
        return sb.toString().replace(Regex("[ \\t]{2,}"), " ").trim()
    }

    private fun isUnsupportedScript(text: String): Boolean {
        val normalized = normalizePunctuation(text)
        var i = 0
        while (i < normalized.length) {
            val codePoint = normalized.codePointAt(i)
            i += Character.charCount(codePoint)
            // Only trigger BMP mode for actual non-Latin LETTERS (Thai, CJK, Arabic, Hindi, etc.),
            // never for punctuation, smart quotes, dashes, or symbols.
            if (codePoint > 0x024F && Character.isLetter(codePoint)) {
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
        val maxWidth = ((G1BitmapRenderer.G1_WIDTH.toFloat() - 32f) * (maxCharsPerLine.toFloat() / DEFAULT_CHARS_PER_LINE.toFloat()))
            .coerceIn(220f, G1BitmapRenderer.G1_WIDTH.toFloat() - 16f)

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

    /** Delegates to the pure formatter so the lens and the HUD preview cannot drift apart. */
    private fun splitIntoLines(text: String, maxChars: Int = maxCharsPerLine): List<String> =
        TranslateHudBuffer.formatLines(text, maxChars)

    companion object {
        const val MIN_CHARS_PER_LINE = 18
        const val MAX_CHARS_PER_LINE_LIMIT = 50
        const val DEFAULT_CHARS_PER_LINE = 33
        private const val MAX_LINES = 4
        private const val SCROLL_SPEED_MS = 800L
        private const val KEEP_ALIVE_INTERVAL_MS = 6000L
        /** Hard top-speed cap between consecutive native 0x09 Teleprompt frames on the wire. */
        private const val MIN_TELEPROMPT_UPDATE_INTERVAL_MS = 450L
        const val MIN_AI_TELEPROMPTER_SPEED = 0.5f
        const val MAX_AI_TELEPROMPTER_SPEED = 2.0f

        /**
         * Pure hold-time calculation for the AI Assistant teleprompter.
         * Higher [aiSpeed] means faster scrolling (shorter hold per line); lower [aiSpeed] means
         * slower scrolling (longer hold per line).
         */
        fun computeAiHoldMs(
            baseHoldMs: Long,
            aiSpeed: Float,
            readPaceMultiplier: Float = 1.0f
        ): Long {
            val safeSpeed = aiSpeed.coerceIn(MIN_AI_TELEPROMPTER_SPEED, MAX_AI_TELEPROMPTER_SPEED)
            val safePace = readPaceMultiplier.coerceIn(0.5f, 2.0f)
            return (baseHoldMs * safePace / safeSpeed).toLong().coerceIn(250L, 4500L)
        }
        /** Blanked-HUD keep-alive; must stay below the glasses' ~12 s sleep window. */
        private const val BLANK_KEEP_ALIVE_INTERVAL_MS = 9_000L
        /**
         * Off while we isolate the live-audio stall: blanking the panes is the newest change in the
         * translate HUD path and must be proven innocent/guilty before it ships again.
         */
        /**
         * Off: blanking the panes stops the glasses microphone stream ~10 s into a session (the
         * firmware drops mic capture once the translate display goes idle), which froze live audio.
         * The policy below is kept for a future design that does not idle the display session.
         */
        private const val ENABLE_HUD_BLANKING = false
        private const val WAKE_UP_SIGNAL = "\u0000" // Hidden internal signal to interrupt coroutine
    }
}

/**
 * Pure sentence-stream formatter for the G1 FW 1.6.6 native Transcribe display (`0x52`).
 *
 * Keeps the user's eye anchored on Row 1:
 * - While a sentence is being spoken, streams smoothly from Row 1 down without shuffling history.
 * - Once a sentence finishes (`.`, `?`, `!`, `。`, `？`, `！`) and the next sentence starts, wipes
 *   the finished sentence completely and begins the new sentence fresh on Row 1.
 * - If a single unpunctuated sentence exceeds 4 lines, flips cleanly to a fresh 4-line page
 *   starting at Row 1 instead of line-by-line scrolling.
 */
object TranscribeSentenceFormatter {
    private val ABBREVIATIONS = setOf("mr.", "mrs.", "ms.", "dr.", "st.", "prof.", "jr.", "sr.")

    fun extractActiveSentence(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return ""

        // Find the last sentence terminator that has non-whitespace content AFTER it
        var lastBoundaryEnd = -1
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            val isCjkEnd = ch == '。' || ch == '？' || ch == '！'
            val isLatinEnd = ch == '.' || ch == '?' || ch == '!'
            if (isCjkEnd) {
                if (hasNonWhitespaceAfter(text, i + 1)) {
                    lastBoundaryEnd = i + 1
                }
            } else if (isLatinEnd) {
                val next = text.getOrNull(i + 1)
                val followedBySpace = next != null && next.isWhitespace()
                if (followedBySpace && hasNonWhitespaceAfter(text, i + 1) && !isAbbreviationEndingAt(text, i)) {
                    lastBoundaryEnd = i + 1
                }
            }
            i++
        }

        return if (lastBoundaryEnd in 1 until text.length) {
            text.substring(lastBoundaryEnd).trim()
        } else {
            text
        }
    }

    /**
     * Splits wrapped [lines] into the 2-part `0x52` Transcribe frame (`part1` = rows 1..2,
     * `part2` = rows 3..4), flipping cleanly to a fresh page when > 4 lines and padding unused
     * rows with `" \n"` so Row 1 stays top-anchored and prior sentences are completely wiped.
     */
    fun formatFourLineParts(lines: List<String>, pageLines: Int = 4): Pair<String, String> {
        val cleaned = lines.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return Pair(" \n \n", " \n \n")
        val pageSize = pageLines.coerceAtLeast(2)
        val activePage = cleaned.chunked(pageSize).last()
        val half = pageSize / 2
        val part1 = buildString {
            for (row in 0 until half) {
                append(activePage.getOrNull(row) ?: " ")
                append('\n')
            }
        }
        val part2 = buildString {
            for (row in half until pageSize) {
                append(activePage.getOrNull(row) ?: " ")
                append('\n')
            }
        }
        return Pair(part1, part2)
    }

    private fun hasNonWhitespaceAfter(text: String, startIndex: Int): Boolean {
        for (j in startIndex until text.length) {
            if (!text[j].isWhitespace()) return true
        }
        return false
    }

    private fun isAbbreviationEndingAt(text: String, dotIndex: Int): Boolean {
        if (text[dotIndex] != '.') return false
        var start = dotIndex
        while (start > 0 && !text[start - 1].isWhitespace()) {
            start--
        }
        val word = text.substring(start, dotIndex + 1).lowercase()
        return word in ABBREVIATIONS
    }
}

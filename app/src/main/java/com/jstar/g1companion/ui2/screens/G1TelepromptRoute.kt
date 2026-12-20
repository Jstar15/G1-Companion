package com.jstar.g1companion.ui2.screens

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.jstar.g1companion.core.G1Event
import com.jstar.g1companion.core.TeleprompterModeWire
import com.jstar.g1companion.repository.G1Repository
import com.jstar.g1companion.transcribe.NativeSpeechTranscriber
import com.jstar.g1companion.ui2.data.TelepromptLayout
import com.jstar.g1companion.ui2.data.TelepromptMode
import com.jstar.g1companion.ui2.data.TelepromptPreferences
import com.jstar.g1companion.ui2.data.TelepromptScript
import com.jstar.g1companion.ui2.data.TelepromptStore
import com.jstar.g1companion.ui2.data.TelepromptText
import com.jstar.g1companion.ui2.data.TelepromptVoiceMatcher
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Largest script body accepted from a file import (~256 KB of characters). */
private const val MAX_IMPORT_CHARS = 256 * 1024
private const val TAG = "G1Teleprompt"

/**
 * Native FW `1.6.6` Teleprompt route (`0x09 / 0x24 / 0x25`):
 * - Files list + `...` settings sheet (Auto-Resume, Multiple Selection, Sort)
 * - Reader / Active view with 5-line lens viewport highlight, live `|↔|` width slider, Edit mode,
 *   and bottom-sheet Settings overlay
 * - Full native BLE protocol across Auto (`0x80`/`0x07`), Manual (`0x81`/`0x03`), and voice-following
 *   AI (`0x82`/`0x07`) modes, with native `0x24` Pause/Resume, 2 s `0x25` heartbeat, and `0x09 0x05` exit
 */
@Composable
fun G1TelepromptRoute(
    repository: G1Repository,
    isConnected: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val store = remember { TelepromptStore(context) }
    var telepromptSettings by remember { mutableStateOf(TelepromptPreferences.load(context)) }
    var scripts by remember { mutableStateOf(store.all(telepromptSettings.sortBy)) }
    var openedScript by remember { mutableStateOf<TelepromptScript?>(null) }
    var creating by remember { mutableStateOf(false) }
    var currentBody by remember { mutableStateOf("") }
    var activeLineIndex by remember { mutableIntStateOf(0) }
    var savedLastLineIndex by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(0) }
    var userManualScrolling by remember { mutableStateOf(false) }
    var lastManualScrollMs by remember { mutableStateOf(0L) }
    var lastManualEnqueueMs by remember { mutableStateOf(0L) }

    var sessionJob by remember { mutableStateOf<Job?>(null) }
    var manualPushJob by remember { mutableStateOf<Job?>(null) }
    var dashboardRestoreJob by remember { mutableStateOf<Job?>(null) }
    var aiSpeechTranscriber by remember { mutableStateOf<NativeSpeechTranscriber?>(null) }
    var aiSpeechJob by remember { mutableStateOf<Job?>(null) }

    val scope = rememberCoroutineScope()
    val cleanupScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Default) }

    fun persistSettings(updated: com.jstar.g1companion.ui2.data.TelepromptSettings) {
        telepromptSettings = updated
        TelepromptPreferences.save(context, updated)
    }

    fun persistLastLine(line: Int) {
        val current = openedScript ?: return
        val clamped = line.coerceAtLeast(0)
        savedLastLineIndex = clamped
        store.updateLastLine(current.id, clamped)
        openedScript = current.copy(lastLineIndex = clamped)
        scripts = store.all(telepromptSettings.sortBy)
    }

    fun stopAiVoiceFollower() {
        aiSpeechJob?.cancel()
        aiSpeechJob = null
        runCatching { aiSpeechTranscriber?.stop() }
        aiSpeechTranscriber = null
    }

    fun stopTelepromptSession() {
        val wasActive = running || sessionJob != null || countdown > 0
        sessionJob?.cancel()
        sessionJob = null
        manualPushJob?.cancel()
        manualPushJob = null
        stopAiVoiceFollower()
        val finalLine = activeLineIndex
        countdown = 0
        running = false
        paused = false
        userManualScrolling = false
        if (wasActive) {
            persistLastLine(finalLine)
            dashboardRestoreJob?.cancel()
            dashboardRestoreJob = cleanupScope.launch {
                runCatching { repository.displayManager.stopNativeTelepromptMode() }
                delay(180L)
                if (!running && !repository.displayManager.isTelepromptModeActive()) {
                    runCatching {
                        repository.dashboardController.applyDashboardModeAndSettings(includeClockSync = false)
                    }
                }
            }
        }
    }

    /**
     * Enqueues the window at [lineIdx] into [G1DisplayManager]'s conflated BLE streamer without
     * ever cancelling an in-flight L->R BLE transfer. When [debounceMs] > 0, rapid successive
     * scroll positions cancel only the pending timer and skip intermediate frames.
     */
    fun pushCurrentWindow(
        lines: List<String>,
        lineIdx: Int,
        manual: Boolean,
        debounceMs: Long = 0L
    ) {
        val safeIdx = lineIdx.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        val window = TelepromptLayout.formatLensWindow(
            lines = lines,
            startLine = safeIdx,
            charsPerLine = telepromptSettings.charsPerLine
        )
        val pct = TelepromptLayout.progressPercent(safeIdx, lines.size)
        manualPushJob?.cancel()
        if (debounceMs <= 0L) {
            lastManualEnqueueMs = System.currentTimeMillis()
            if (running) {
                repository.displayManager.enqueueNativeTelepromptWindow(
                    windowText = window,
                    manual = manual,
                    progressPercent = pct
                )
            }
        } else {
            manualPushJob = scope.launch {
                delay(debounceMs)
                if (running) {
                    lastManualEnqueueMs = System.currentTimeMillis()
                    repository.displayManager.enqueueNativeTelepromptWindow(
                        windowText = window,
                        manual = manual,
                        progressPercent = pct
                    )
                }
            }
        }
    }

    // If BLE connection drops mid-session, stop cleanly instead of sending orphaned updates
    LaunchedEffect(isConnected) {
        if (!isConnected && (running || countdown > 0)) {
            Log.w(TAG, "Glasses disconnected during teleprompt; stopping session cleanly")
            stopTelepromptSession()
        }
    }

    // Listen to G1 temple TouchBar taps while teleprompter is running (L = back, R = forward)
    LaunchedEffect(running, isConnected) {
        if (!running || !isConnected) return@LaunchedEffect
        val g1 = repository.connectedG1 ?: return@LaunchedEffect
        launch {
            g1.leftDeviceEvents.collect { event ->
                if (!running) return@collect
                if (event is G1Event.TouchpadSingleTap) {
                    val lines = TelepromptLayout.wrapLines(currentBody, telepromptSettings.charsPerLine)
                    if (lines.isEmpty()) return@collect
                    val step = if (telepromptSettings.mode == TelepromptMode.Manual) 2 else 1
                    val next = (activeLineIndex - step).coerceAtLeast(0)
                    if (next != activeLineIndex) {
                        activeLineIndex = next
                        pushCurrentWindow(
                            lines = lines,
                            lineIdx = next,
                            manual = telepromptSettings.mode == TelepromptMode.Manual
                        )
                    }
                }
            }
        }
        launch {
            g1.rightDeviceEvents.collect { event ->
                if (!running) return@collect
                if (event is G1Event.TouchpadSingleTap) {
                    val lines = TelepromptLayout.wrapLines(currentBody, telepromptSettings.charsPerLine)
                    if (lines.isEmpty()) return@collect
                    val step = if (telepromptSettings.mode == TelepromptMode.Manual) 2 else 1
                    val next = (activeLineIndex + step).coerceAtMost(lines.lastIndex)
                    if (next != activeLineIndex) {
                        activeLineIndex = next
                        pushCurrentWindow(
                            lines = lines,
                            lineIdx = next,
                            manual = telepromptSettings.mode == TelepromptMode.Manual
                        )
                    }
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                            val buffer = CharArray(8 * 1024)
                            val builder = StringBuilder()
                            while (builder.length < MAX_IMPORT_CHARS) {
                                val want = minOf(buffer.size, MAX_IMPORT_CHARS - builder.length)
                                val read = reader.read(buffer, 0, want)
                                if (read <= 0) break
                                builder.append(buffer, 0, read)
                            }
                            builder.toString()
                        }
                    }.getOrNull().orEmpty()
                }
                if (text.isNotBlank()) {
                    val now = System.currentTimeMillis()
                    val script = TelepromptScript(
                        id = now,
                        title = TelepromptText.titleFrom(text),
                        body = text,
                        updatedAtMillis = now,
                        createdAtMillis = now,
                        lastLineIndex = 0
                    )
                    store.upsert(script)
                    scripts = store.all(telepromptSettings.sortBy)
                    openedScript = script
                    creating = false
                    currentBody = script.body
                    activeLineIndex = 0
                    savedLastLineIndex = 0
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            stopTelepromptSession()
        }
    }

    if (openedScript != null || creating) {
        val current = openedScript
        BackHandler {
            if (showSettingsSheet) {
                showSettingsSheet = false
            } else {
                if (running || countdown > 0) stopTelepromptSession()
                if (current == null && currentBody.isNotBlank()) {
                    val now = System.currentTimeMillis()
                    val script = TelepromptScript(
                        id = now,
                        title = TelepromptText.titleFrom(currentBody),
                        body = currentBody,
                        updatedAtMillis = now,
                        createdAtMillis = now,
                        lastLineIndex = activeLineIndex
                    )
                    store.upsert(script)
                    scripts = store.all(telepromptSettings.sortBy)
                } else if (current != null && currentBody != current.body && currentBody.isNotBlank()) {
                    val now = System.currentTimeMillis()
                    val script = current.copy(
                        body = currentBody,
                        updatedAtMillis = now,
                        lastLineIndex = activeLineIndex
                    )
                    store.upsert(script)
                    scripts = store.all(telepromptSettings.sortBy)
                } else if (current != null) {
                    persistLastLine(activeLineIndex)
                }
                openedScript = null
                creating = false
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            G1TelepromptEditorScreen(
                script = current,
                startInEditMode = creating,
                settings = telepromptSettings,
                isRunning = running,
                isPaused = paused,
                isConnected = isConnected,
                activeLineIndex = activeLineIndex,
                savedLastLineIndex = savedLastLineIndex,
                countdown = countdown,
                onBodyChange = { currentBody = it },
                onSave = { title, body ->
                    val now = System.currentTimeMillis()
                    val script = TelepromptScript(
                        id = current?.id ?: now,
                        title = title.ifBlank { TelepromptText.titleFrom(body) },
                        body = body,
                        updatedAtMillis = now,
                        createdAtMillis = current?.createdAtMillis ?: now,
                        lastLineIndex = activeLineIndex
                    )
                    store.upsert(script)
                    scripts = store.all(telepromptSettings.sortBy)
                    openedScript = script
                    creating = false
                    currentBody = body
                },
                onWidthChange = { fraction ->
                    val chars = TelepromptLayout.widthFractionToChars(fraction)
                    persistSettings(
                        telepromptSettings.copy(
                            widthFraction = fraction,
                            charsPerLine = chars
                        )
                    )
                    if (running) {
                        val lines = TelepromptLayout.wrapLines(currentBody, chars)
                        if (lines.isNotEmpty()) {
                            val clamped = activeLineIndex.coerceIn(0, lines.lastIndex)
                            activeLineIndex = clamped
                            pushCurrentWindow(
                                lines = lines,
                                lineIdx = clamped,
                                manual = telepromptSettings.mode == TelepromptMode.Manual,
                                debounceMs = 180L
                            )
                        }
                    }
                },
                onActiveLineScrolled = { newLine, isScrolling ->
                    val lines = TelepromptLayout.wrapLines(currentBody, telepromptSettings.charsPerLine)
                    val clamped = newLine.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
                    val now = System.currentTimeMillis()
                    userManualScrolling = isScrolling
                    lastManualScrollMs = now
                    val lineChanged = clamped != activeLineIndex
                    if (lineChanged) {
                        activeLineIndex = clamped
                    }
                    if (running && lines.isNotEmpty()) {
                        val isManualMode = telepromptSettings.mode == TelepromptMode.Manual
                        if (!isScrolling) {
                            // Finger lifted / fling settled: immediately sync final landing line
                            pushCurrentWindow(
                                lines = lines,
                                lineIdx = clamped,
                                manual = isManualMode,
                                debounceMs = 0L
                            )
                        } else if (lineChanged) {
                            // While dragging/flinging fast: skip intermediate lines and cap preview
                            // updates to <= ~1.8/sec, with a 240ms settle debounce if finger pauses.
                            val elapsed = now - lastManualEnqueueMs
                            if (elapsed >= 550L) {
                                pushCurrentWindow(
                                    lines = lines,
                                    lineIdx = clamped,
                                    manual = isManualMode,
                                    debounceMs = 0L
                                )
                            } else {
                                pushCurrentWindow(
                                    lines = lines,
                                    lineIdx = clamped,
                                    manual = isManualMode,
                                    debounceMs = 240L
                                )
                            }
                        }
                    }
                },
                onContinueFromLastView = {
                    val lines = TelepromptLayout.wrapLines(currentBody, telepromptSettings.charsPerLine)
                    activeLineIndex = savedLastLineIndex.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
                },
                onOpenSettings = { showSettingsSheet = true },
                onTogglePause = {
                    if (!running) return@G1TelepromptEditorScreen
                    val nextPaused = !paused
                    paused = nextPaused
                    scope.launch(Dispatchers.IO) {
                        repository.displayManager.setNativeTelepromptPaused(nextPaused)
                    }
                },
                onStart = { body ->
                    currentBody = body
                    dashboardRestoreJob?.cancel()
                    dashboardRestoreJob = null
                    sessionJob?.cancel()
                    sessionJob = scope.launch {
                        if (repository.connectedG1 == null) return@launch
                        val lines = TelepromptLayout.wrapLines(body, telepromptSettings.charsPerLine)
                        if (lines.isEmpty()) return@launch

                        // Optional countdown before the first frame reaches the glasses
                        for (second in telepromptSettings.countdownSeconds downTo 1) {
                            countdown = second
                            delay(1_000L)
                        }
                        countdown = 0

                        val startIdx = if (activeLineIndex >= lines.lastIndex && lines.size > 1) {
                            0
                        } else {
                            activeLineIndex.coerceIn(0, lines.lastIndex)
                        }
                        activeLineIndex = startIdx
                        paused = false
                        running = true

                        val mode = telepromptSettings.mode
                        val modeWire = when (mode) {
                            TelepromptMode.Auto -> TeleprompterModeWire.AUTO
                            TelepromptMode.Manual -> TeleprompterModeWire.MANUAL
                            TelepromptMode.AI -> TeleprompterModeWire.AI
                        }
                        val firstWindow = TelepromptLayout.formatLensWindow(
                            lines = lines,
                            startLine = startIdx,
                            charsPerLine = telepromptSettings.charsPerLine
                        )
                        val firstPct = TelepromptLayout.progressPercent(startIdx, lines.size)

                        val started = withContext(Dispatchers.IO) {
                            repository.displayManager.startNativeTelepromptMode(
                                windowText = firstWindow,
                                mode = modeWire,
                                progressPercent = firstPct
                            )
                        }
                        Log.i(TAG, "Native teleprompt started: mode=$mode startLine=$startIdx pct=$firstPct ok=$started")

                        when (mode) {
                            TelepromptMode.Manual -> {
                                // Manual mode stays alive via 2s 0x25 heartbeat; scrolls via finger drag or TouchBar
                                while (isActive && running) {
                                    delay(500L)
                                }
                            }

                            TelepromptMode.AI -> {
                                // Voice-following AI mode using on-device Android SpeechRecognizer
                                val hasMicPerm = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasMicPerm) {
                                    val recognizer = NativeSpeechTranscriber(
                                        scope = scope,
                                        context = context,
                                        allowExternalAudioPipe = false
                                    ).apply {
                                        sourceLanguage = Locale.getDefault().language.ifBlank { "en" }
                                        onFinalPhrase = { finalText ->
                                            if (running && !paused && finalText.isNotBlank()) {
                                                val next = TelepromptVoiceMatcher.advanceLineIndex(
                                                    lines = lines,
                                                    currentLine = activeLineIndex,
                                                    spokenText = finalText
                                                )
                                                if (next > activeLineIndex) {
                                                    activeLineIndex = next
                                                    pushCurrentWindow(lines, next, manual = false)
                                                }
                                            }
                                        }
                                    }
                                    aiSpeechTranscriber = recognizer
                                    recognizer.start()
                                    aiSpeechJob = scope.launch {
                                        recognizer.partialTranscript.collect { partial ->
                                            if (!running || paused || partial.isBlank()) return@collect
                                            val next = TelepromptVoiceMatcher.advanceLineIndex(
                                                lines = lines,
                                                currentLine = activeLineIndex,
                                                spokenText = partial
                                            )
                                            if (next > activeLineIndex) {
                                                activeLineIndex = next
                                                pushCurrentWindow(lines, next, manual = false)
                                            }
                                        }
                                    }
                                } else {
                                    Log.w(TAG, "AI teleprompt: RECORD_AUDIO not granted; manual/TouchBar scroll still active")
                                }
                                while (isActive && running) {
                                    delay(500L)
                                }
                            }

                            TelepromptMode.Auto -> {
                                while (isActive && running) {
                                    delay(
                                        TelepromptLayout.windowDelayMillis(
                                            telepromptSettings.charsPerLine,
                                            telepromptSettings.wordsPerMinute
                                        )
                                    )
                                    // Yield cleanly while paused or while the user is manually scrolling
                                    if (paused || userManualScrolling ||
                                        (System.currentTimeMillis() - lastManualScrollMs) < 900L
                                    ) {
                                        continue
                                    }
                                    val next = activeLineIndex + 1
                                    if (next > lines.lastIndex) {
                                        if (telepromptSettings.loop) {
                                            activeLineIndex = 0
                                        } else {
                                            break
                                        }
                                    } else {
                                        activeLineIndex = next
                                    }
                                    val window = TelepromptLayout.formatLensWindow(
                                        lines = lines,
                                        startLine = activeLineIndex,
                                        charsPerLine = telepromptSettings.charsPerLine
                                    )
                                    val pct = TelepromptLayout.progressPercent(activeLineIndex, lines.size)
                                    repository.displayManager.enqueueNativeTelepromptWindow(
                                        windowText = window,
                                        manual = false,
                                        progressPercent = pct
                                    )
                                }
                                if (running) {
                                    stopTelepromptSession()
                                }
                            }
                        }
                    }
                },
                onStop = { stopTelepromptSession() },
                onBack = {
                    if (running || countdown > 0) stopTelepromptSession()
                    persistLastLine(activeLineIndex)
                    openedScript = null
                    creating = false
                }
            )

            if (showSettingsSheet) {
                G1TelepromptSettingsScreen(
                    settings = telepromptSettings,
                    wordCount = TelepromptText.wordCount(currentBody),
                    asBottomSheet = true,
                    onChange = { persistSettings(it) },
                    onDone = { showSettingsSheet = false }
                )
            }
        }
    } else {
        G1TelepromptScreen(
            scripts = scripts,
            autoResume = telepromptSettings.autoResumeToLastPosition,
            sortBy = telepromptSettings.sortBy,
            onToggleAutoResume = { enabled ->
                persistSettings(telepromptSettings.copy(autoResumeToLastPosition = enabled))
            },
            onChangeSort = { sort ->
                persistSettings(telepromptSettings.copy(sortBy = sort))
                scripts = store.all(sort)
            },
            onOpen = { script ->
                openedScript = script
                creating = false
                currentBody = script.body
                savedLastLineIndex = script.lastLineIndex
                val lines = TelepromptLayout.wrapLines(script.body, telepromptSettings.charsPerLine)
                activeLineIndex = if (telepromptSettings.autoResumeToLastPosition) {
                    script.lastLineIndex.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
                } else {
                    0
                }
            },
            onNew = {
                openedScript = null
                creating = true
                currentBody = ""
                activeLineIndex = 0
                savedLastLineIndex = 0
            },
            onImport = { importLauncher.launch("text/plain") },
            onDeleteSelected = { ids ->
                store.deleteAll(ids)
                scripts = store.all(telepromptSettings.sortBy)
            },
            onBack = onBack
        )
    }
}

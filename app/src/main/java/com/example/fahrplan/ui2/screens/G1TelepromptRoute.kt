package com.example.fahrplan.ui2.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.example.fahrplan.core.G1
import com.example.fahrplan.ui2.data.TelepromptScript
import com.example.fahrplan.ui2.data.TelepromptStore
import com.example.fahrplan.ui2.data.TelepromptText
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.launch

/**
 * Teleprompt route: local script library + editor, pushing text to the glasses through the existing
 * `initTeleprompter` / `exitTeleprompter` protocol calls.
 */
@Composable
fun G1TelepromptRoute(
    g1Provider: () -> G1?,
    isConnected: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val store = remember { TelepromptStore(context) }
    var scripts by remember { mutableStateOf(store.all()) }
    var editing by remember { mutableStateOf<TelepromptScript?>(null) }
    var creating by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var currentBody by remember { mutableStateOf("") }
    var scrollJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var telepromptSettings by remember {
        mutableStateOf(com.example.fahrplan.ui2.data.TelepromptPreferences.load(context))
    }
    var showSettings by remember { mutableStateOf(false) }
    var countdown by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull().orEmpty()
            if (text.isNotBlank()) {
                val now = System.currentTimeMillis()
                val script = TelepromptScript(
                    id = now,
                    title = TelepromptText.titleFrom(text),
                    body = text,
                    updatedAtMillis = now
                )
                store.upsert(script)
                scripts = store.all()
                editing = script
            }
        }
    }

    if (showSettings) {
        com.example.fahrplan.ui2.screens.G1TelepromptSettingsScreen(
            settings = telepromptSettings,
            wordCount = com.example.fahrplan.ui2.data.TelepromptText.wordCount(currentBody),
            onChange = {
                telepromptSettings = it
                com.example.fahrplan.ui2.data.TelepromptPreferences.save(context, it)
            },
            onDone = { showSettings = false }
        )
        return
    }

    if (editing != null || creating) {
        val current = editing
        BackHandler {
            val body = currentBody
            if (body.isNotBlank()) {
                val now = System.currentTimeMillis()
                store.upsert(
                    TelepromptScript(
                        id = current?.id ?: now,
                        title = TelepromptText.titleFrom(body),
                        body = body,
                        updatedAtMillis = now
                    )
                )
                scripts = store.all()
            }
            editing = null
            creating = false
        }
        G1TelepromptEditorScreen(
            script = current,
            isRunning = running,
            isConnected = isConnected,
            onBodyChange = { currentBody = it },
            onSave = { body ->
                val now = System.currentTimeMillis()
                val script = TelepromptScript(
                    id = current?.id ?: now,
                    title = TelepromptText.titleFrom(body),
                    body = body,
                    updatedAtMillis = now
                )
                store.upsert(script)
                scripts = store.all()
                editing = script
                creating = false
            },
            onOpenSettings = { showSettings = true },
            countdown = countdown,
            onStart = { body ->
                scrollJob?.cancel()
                scrollJob = scope.launch {
                    val g1 = g1Provider() ?: return@launch
                    val lines = com.example.fahrplan.ui2.data.TelepromptLayout
                        .wrapLines(body, telepromptSettings.charsPerLine)
                        .filter { it.isNotBlank() }
                    if (lines.isEmpty()) return@launch
                    // Optional countdown before the first page reaches the lens.
                    for (second in telepromptSettings.countdownSeconds downTo 1) {
                        countdown = second
                        kotlinx.coroutines.delay(1_000)
                    }
                    countdown = 0
                    // FW 1.6.6 only accepts 0x09 frames inside an initialised session (0x39/0x50).
                    if (!g1.startNativeTeleprompt()) {
                        running = false
                        return@launch
                    }
                    running = true
                    // 1) Init page: the first seven-line window, with the 0x8000 init flag.
                    val firstWindow = lines.take(7)
                    var seq = 1
                    g1.teleprompterPage(
                        seq = seq++,
                        page = 1,
                        lines = firstWindow.size,
                        text = firstWindow.joinToString("\n"),
                        flags = 0x8000
                    )
                    // 2) Paint the first seven-line window immediately (init alone leaves the lens
                    //    blank on FW 1.6.6), then scroll one line at a time.
                    g1.teleprompterWindow(
                        seq = seq++,
                        page = 1,
                        lines = 7,
                        text = firstWindow.joinToString("\n")
                    )
                    g1.teleprompterTick(0)
                    var step = 0
                    while (coroutineContext.isActive) {
                        kotlinx.coroutines.delay(
                            com.example.fahrplan.ui2.data.TelepromptLayout.windowDelayMillis(
                                telepromptSettings.charsPerLine,
                                telepromptSettings.wordsPerMinute
                            )
                        )
                        step++
                        val window = lines.drop(step).take(7)
                        if (window.isEmpty()) {
                            if (telepromptSettings.loop) {
                                step = 0
                                continue
                            }
                            break
                        }
                        g1.teleprompterWindow(
                            seq = seq++,
                            page = 1,
                            lines = 7,
                            text = window.joinToString("\n")
                        )
                        g1.teleprompterTick(step)
                    }
                }
            },
            onStop = {
                scrollJob?.cancel()
                scrollJob = null
                scope.launch {
                    g1Provider()?.exitTeleprompter()
                    // Fully close the native session so the next Start can re-initialise it.
                    g1Provider()?.stopDisplaying()
                    running = false
                }
            },
            onBack = {
                editing = null
                creating = false
            }
        )
    } else {
        G1TelepromptScreen(
            scripts = scripts,
            onOpen = {
                editing = it
                currentBody = it.body
            },
            onNew = {
                editing = null
                creating = true
                currentBody = ""
            },
            onImport = { importLauncher.launch("text/plain") },
            onDelete = { script ->
                store.delete(script.id)
                scripts = store.all()
            },
            onSettings = { showSettings = true },
            onBack = onBack
        )
    }
}

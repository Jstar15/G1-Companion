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
            onStart = { body ->
                scope.launch {
                    val ok = g1Provider()?.initTeleprompter(body) ?: false
                    running = ok
                }
            },
            onStop = {
                scope.launch {
                    g1Provider()?.exitTeleprompter()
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
            onBack = onBack
        )
    }
}

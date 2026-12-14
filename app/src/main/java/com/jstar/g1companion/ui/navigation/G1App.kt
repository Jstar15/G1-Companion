package com.jstar.g1companion.ui.navigation

import android.Manifest
import android.os.Build
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.jstar.g1companion.core.G1ShortcutAction
import com.jstar.g1companion.core.G1ShortcutTrigger
import com.jstar.g1companion.core.ShortcutTriggerMapper
import com.jstar.g1companion.repository.G1Repository
import com.jstar.g1companion.transcribe.AIToolCall
import com.jstar.g1companion.transcribe.AIToolRegistry
import com.jstar.g1companion.ui2.dev.AudioBenchmarkScreen
import com.jstar.g1companion.viewmodel.AIAssistantViewModel
import com.jstar.g1companion.viewmodel.NavigateViewModel
import com.jstar.g1companion.viewmodel.ConnectionViewModel
import com.jstar.g1companion.viewmodel.DeviceSettingsViewModel
import com.jstar.g1companion.viewmodel.LiveTranslationViewModel
import com.jstar.g1companion.viewmodel.LiveTranscriptionViewModel
import com.jstar.g1companion.viewmodel.VoiceNotesViewModel
import com.jstar.g1companion.viewmodel.SettingsViewModel
import com.jstar.g1companion.viewmodel.EventMonitorViewModel
import com.jstar.g1companion.viewmodel.DownloaderViewModel
import com.jstar.g1companion.viewmodel.TextTranslationViewModel
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed class Screen(val route: String) {
    object UiGallery : Screen("ui_gallery")
    object UiCompanionSettings : Screen("ui_companion")
    object UiHome : Screen("ui_home")
    object UiMyG1 : Screen("ui_my_g1")
    object UiTranslate : Screen("ui_translate")
    object UiTranscribe : Screen("ui_transcribe")
    object UiTranslateSettings : Screen("ui_translate_settings")
    object UiTranslateModel : Screen("ui_translate_model")
    object UiTranscribeSettings : Screen("ui_transcribe_settings")
    object UiTranscribeModel : Screen("ui_transcribe_model")
    object UiTranscribeLanguage : Screen("ui_transcribe_language")
    object UiTranslateMic : Screen("ui_translate_mic")
    object UiTranscribeMic : Screen("ui_transcribe_mic")
    object UiTranslationPacks : Screen("ui_translation_packs")
    object UiSettings : Screen("ui_settings")
    object UiTouchBar : Screen("ui_touchbar")
    object UiDeviceInfo : Screen("ui_device_info")
    object UiHeadUp : Screen("ui_headup")
    object UiAssistant : Screen("ui_assistant")
    object UiAssistantChat : Screen("ui_assistant_chat")
    object UiAssistantSettings : Screen("ui_assistant_settings")
    object UiAssistantModel : Screen("ui_assistant_model")
    object UiAssistantLanguage : Screen("ui_assistant_language")
    object UiQuickNoteSettings : Screen("ui_quick_note_settings")
    object UiTelepromptSettings : Screen("ui_teleprompt_settings")
    object UiBrightness : Screen("ui_brightness")
    object UiNavigate : Screen("ui_navigate")
    object UiNavigationSettings : Screen("ui_navigation_settings")
    object UiDisplay : Screen("ui_display")
    object UiDashboardSettings : Screen("ui_dashboard")
    object UiReset : Screen("ui_reset")
    object UiModels : Screen("ui_models")
    object UiQuickNote : Screen("ui_quick_note")
    object UiWalkieTalkie : Screen("ui_walkie_talkie")
    object UiWalkieTalkieSettings : Screen("ui_walkie_talkie_settings")
    object UiNoteDetailLatest : Screen("ui_note_detail")
    object UiNoteDetail : Screen("ui_note_detail/{noteId}") {
        fun route(noteId: Long) = "ui_note_detail/$noteId"
    }
    object UiTextTranslate : Screen("ui_text_translate")
    object UiEventLog : Screen("ui_event_log")
    object UiNotifApps : Screen("ui_notif_apps")
    object UiMicTest : Screen("ui_mic_test")
    object UiApiKeys : Screen("ui_api_keys")
    object UiTeleprompt : Screen("ui_teleprompt")
    object UiTheme : Screen("ui_theme")
    object UiNotification : Screen("ui_notification")
    object UiSplash : Screen("ui_splash")
    object UiOnboarding : Screen("ui_onboarding")
    object UiConnectGuide : Screen("ui_connect")
    object UiAdvancedAudio : Screen("ui_advanced_audio")
    object AudioBenchmark : Screen("audio_benchmark")
}

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
fun G1App(
    factory: ViewModelProvider.Factory,
    settingsViewModel: SettingsViewModel,
    repository: G1Repository,
) {
    val navController = rememberNavController()
    // Paint the palette selected in Settings (Automatic follows the phone).
    val themeMode by settingsViewModel.themeMode.collectAsState()
    androidx.compose.runtime.LaunchedEffect(themeMode) {
        com.jstar.g1companion.ui2.theme.G1Appearance.mode = themeMode
    }
    // Push the dashboard panel flags once the glasses are connected, so the lens knows which
    // panels to draw instead of waiting on data it will never get.
    val dashCtx = androidx.compose.ui.platform.LocalContext.current
    val dashboardConnected by repository.isConnected.collectAsState()
    androidx.compose.runtime.LaunchedEffect(dashboardConnected) {
        if (dashboardConnected) {
            kotlinx.coroutines.delay(2_500)
            // Never blast Dashboard layout/nudge frames over an active Translate/Transcribe/AI/Navigate session.
            if (repository.displayManager.isInNativeMode()) return@LaunchedEffect
            val cfg = com.jstar.g1companion.dashboard.DashboardPrefs(dashCtx).load()
            runCatching { repository.sendDashboardSettings(cfg.toJson()) }
            runCatching {
                repository.sendDashboardLayout(
                    com.jstar.g1companion.dashboard.DashboardLayoutFrame.build(
                        seq = 0x30,
                        mode = cfg.mode
                    )
                )
            }
            // After a reconnect the lens wakes with an empty dashboard and sits on "Loading" until
            // something nudges it. Re-send a content slot for the panel modes and then the nudge.
            if (cfg.mode != com.jstar.g1companion.dashboard.DashboardDisplayMode.MINIMAL) {
                kotlinx.coroutines.delay(80)
                runCatching {
                    repository.sendDashboardContent(
                        com.jstar.g1companion.dashboard.DashboardContentFrame.build(seq = 0x31)
                    )
                }
            }
            kotlinx.coroutines.delay(80)
            runCatching {
                repository.sendDashboardNudge(
                    com.jstar.g1companion.dashboard.DashboardLayoutFrame.nudge(0x32)
                )
            }
        }
    }
    // Dev-only deep link into the new UI (`adb ... --es ui_route ui_translate`), used by the
    // visual-diff harness so screenshots do not depend on tap coordinates. When a route is
    // requested the splash stops auto-advancing, otherwise its onReady would replace the shot.
    // VERIFY_BUILD is a QA-only BuildConfig flag (-PVERIFY_BUILD) so the *minified release* can be
    // walked through the same routes; it is false in every shipped build.
    val startContext = androidx.compose.ui.platform.LocalContext.current
    val deepLinkRoute = androidx.compose.runtime.remember {
        if (com.jstar.g1companion.BuildConfig.DEBUG || com.jstar.g1companion.BuildConfig.VERIFY_BUILD) {
            (startContext as? android.app.Activity)
                ?.intent?.getStringExtra("ui_route")?.takeIf { it.isNotBlank() }
        } else {
            null
        }
    }
    androidx.compose.runtime.LaunchedEffect(deepLinkRoute) {
        if (deepLinkRoute != null) {
            navController.navigate(deepLinkRoute) {
                launchSingleTop = true
                popUpTo(Screen.UiSplash.route) { inclusive = true }
            }
        }
    }
    val pendingBenchmark by com.jstar.g1companion.audio.AudioBenchmarkRunner.launchRequest.collectAsState()
    LaunchedEffect(pendingBenchmark) {
        if (pendingBenchmark != null) {
            navController.navigate(Screen.AudioBenchmark.route) {
                launchSingleTop = true
            }
        }
    }
    // Hoisted ViewModels so hardware shortcuts (AI, Translate, Transcribe, Cancel All) work from anywhere
    val connectionViewModel: ConnectionViewModel = viewModel(factory = factory)
    // Shared so Home's Brightness/Silent tiles reflect changes made on the detail screens.
    val deviceSettingsViewModel: DeviceSettingsViewModel = viewModel(factory = factory)
    val aiAssistantViewModel: AIAssistantViewModel = viewModel(factory = factory)
    val navigateViewModel: NavigateViewModel = viewModel(factory = factory)
    // Hoisted so the Event Log keeps the whole session and "Export Diagnostics" can include it
    // without having to visit the log screen first.
    val eventMonitorViewModel: EventMonitorViewModel = viewModel(factory = factory)
    val liveTranslationViewModel: LiveTranslationViewModel = viewModel(factory = factory)
    val liveTranscriptionViewModel: LiveTranscriptionViewModel = viewModel(factory = factory)
    // Hoisted so holding the right TouchBar records a Quick Note from any screen, like the original.
    val voiceNotesViewModel: VoiceNotesViewModel = viewModel(factory = factory)

    val walkieScope = androidx.compose.runtime.rememberCoroutineScope()
    val walkieContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val headUpNewsController = androidx.compose.runtime.remember {
        com.jstar.g1companion.dashboard.HeadUpNewsController(
            context = walkieContext,
            repository = repository,
            scope = walkieScope
        )
    }
    androidx.compose.runtime.LaunchedEffect(dashboardConnected) {
        headUpNewsController.onConnectedChanged(dashboardConnected)
    }
    val walkieController = androidx.compose.runtime.remember {
        com.jstar.g1companion.viewmodel.WalkieTalkieController(
            appContext = walkieContext,
            settings = settingsViewModel,
            repository = repository,
            scope = walkieScope
        )
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { walkieController.dispose() }
    }

    // Centralized dynamic G1 hardware gesture shortcut dispatcher
    LaunchedEffect(Unit) {
        val shortcutMutex = Mutex()
        var lastTriggerMs = 0L
        var lastHudLaunchMs = 0L
        var glassesIdleOrInCase = false
        var lastLeftDoubleTapMs = 0L
        Log.i("G1Shortcuts", "Shortcut dispatcher active (connected=${repository.isConnected.value})")

        fun updateWearOrCaseState(event: com.jstar.g1companion.core.G1Event): Boolean {
            when (event) {
                is com.jstar.g1companion.core.G1Event.NotWorn,
                is com.jstar.g1companion.core.G1Event.InCaseLidOpen,
                is com.jstar.g1companion.core.G1Event.InCaseLidClosedCharging -> {
                    glassesIdleOrInCase = true
                    return true
                }
                is com.jstar.g1companion.core.G1Event.GlassesSideCharging -> {
                    glassesIdleOrInCase = event.isCharging
                    return true
                }
                is com.jstar.g1companion.core.G1Event.Worn -> {
                    glassesIdleOrInCase = false
                    return true
                }
                else -> return false
            }
        }

        suspend fun reassertActiveHud() {
            when {
                aiAssistantViewModel.liveTranscriptionController.isListening.value -> {
                    repository.displayManager.startNativeAIMode()
                }
                liveTranslationViewModel.liveTranscriptionController.isListening.value -> {
                    repository.displayManager.startNativeTranslateMode(
                        settingsViewModel.sourceLanguage.value,
                        settingsViewModel.targetLanguage.value
                    )
                }
                liveTranscriptionViewModel.liveTranscriptionController.isListening.value -> {
                    repository.displayManager.startNativeTranscribeMode()
                }
            }
        }

        suspend fun dispatchShortcut(trigger: G1ShortcutTrigger) = shortcutMutex.withLock {
            val action = settingsViewModel.actionFor(trigger)
            Log.i("G1Shortcuts", "Trigger=$trigger -> Action=$action")
            if (action == G1ShortcutAction.NONE) return@withLock

            val now = System.currentTimeMillis()
            val minDebounce = if (action == G1ShortcutAction.CANCEL_ALL) 500L else 1800L
            if (now - lastTriggerMs < minDebounce) {
                Log.d("G1Shortcuts", "Debounced $trigger (${now - lastTriggerMs}ms)")
                return@withLock
            }
            lastTriggerMs = now
            if ((trigger == G1ShortcutTrigger.HEAD_UP_TILT || trigger == G1ShortcutTrigger.LEFT_PRESS_HOLD) &&
                action != G1ShortcutAction.CANCEL_ALL
            ) {
                lastHudLaunchMs = now
            }

            // Any running session must only end via CANCEL_ALL (the right double-tap default) or the
            // in-app Stop button. Head-Up Tilt and Left Press-Hold fire during normal use and used to
            // kill a live session through stopOnlyRunningModes(): device logs showed a stem event
            // stopping Live Translation mid-session. Ignore any other action while a mode is running.
            val activeMode = when {
                aiAssistantViewModel.liveTranscriptionController.isListening.value -> G1ShortcutAction.AI_ASSISTANT
                liveTranslationViewModel.liveTranscriptionController.isListening.value -> G1ShortcutAction.LIVE_TRANSLATE
                liveTranscriptionViewModel.liveTranscriptionController.isListening.value -> G1ShortcutAction.TRANSCRIBE
                else -> null
            }
            if (activeMode != null && action != G1ShortcutAction.CANCEL_ALL && action != activeMode) {
                Log.i("G1Shortcuts", "Ignored $trigger ($action) while $activeMode is active")
                return@withLock
            }

            fun stopOnlyRunningModes(except: G1ShortcutAction? = null): Boolean {
                var stoppedAny = false
                if (except != G1ShortcutAction.AI_ASSISTANT &&
                    aiAssistantViewModel.liveTranscriptionController.isListening.value
                ) {
                    aiAssistantViewModel.stopSession()
                    stoppedAny = true
                }
                if (except != G1ShortcutAction.LIVE_TRANSLATE &&
                    liveTranslationViewModel.liveTranscriptionController.isListening.value
                ) {
                    liveTranslationViewModel.stopLiveTranscription()
                    stoppedAny = true
                }
                if (except != G1ShortcutAction.TRANSCRIBE &&
                    liveTranscriptionViewModel.liveTranscriptionController.isListening.value
                ) {
                    liveTranscriptionViewModel.stopLiveTranscription()
                    stoppedAny = true
                }
                return stoppedAny
            }

            val hudSettleDelayMs = when (trigger) {
                G1ShortcutTrigger.HEAD_UP_TILT -> 120L
                G1ShortcutTrigger.LEFT_PRESS_HOLD -> 180L
                G1ShortcutTrigger.RIGHT_DOUBLE_TAP -> 220L
            }

            when (action) {
                G1ShortcutAction.CANCEL_ALL -> {
                    stopOnlyRunningModes(except = null)
                    navigateViewModel.stopDemoOrMirror()
                    repository.displayManager.stopNativeMode()
                }
                G1ShortcutAction.AI_ASSISTANT -> {
                    delay(hudSettleDelayMs)
                    if (aiAssistantViewModel.liveTranscriptionController.isListening.value) {
                        // Re-assert Even AI HUD in case G1 firmware cleared/covered it
                        repository.displayManager.startNativeAIMode()
                        return@withLock
                    }
                    if (stopOnlyRunningModes(except = G1ShortcutAction.AI_ASSISTANT)) delay(150L)
                    aiAssistantViewModel.startSession()
                }
                G1ShortcutAction.LIVE_TRANSLATE -> {
                    delay(hudSettleDelayMs)
                    if (liveTranslationViewModel.liveTranscriptionController.isListening.value) {
                        // Re-assert Translate HUD in case G1 firmware cleared/covered it
                        repository.displayManager.startNativeTranslateMode(
                            settingsViewModel.sourceLanguage.value,
                            settingsViewModel.targetLanguage.value
                        )
                        return@withLock
                    }
                    if (stopOnlyRunningModes(except = G1ShortcutAction.LIVE_TRANSLATE)) delay(150L)
                    liveTranslationViewModel.startLiveTranscription()
                }
                G1ShortcutAction.TRANSCRIBE -> {
                    delay(hudSettleDelayMs)
                    if (liveTranscriptionViewModel.liveTranscriptionController.isListening.value) {
                        // Re-assert Transcribe HUD in case G1 firmware cleared/covered it
                        repository.displayManager.startNativeTranscribeMode()
                        return@withLock
                    }
                    if (stopOnlyRunningModes(except = G1ShortcutAction.TRANSCRIBE)) delay(150L)
                    liveTranscriptionViewModel.startLiveTranscription()
                }
                G1ShortcutAction.NONE -> Unit
            }
        }

        launch {
            repository.isConnected.flatMapLatest { connected ->
                if (connected) repository.connectedG1?.leftDeviceEvents ?: emptyFlow() else emptyFlow()
            }.collect { event ->
                if (updateWearOrCaseState(event)) return@collect
                if (event is com.jstar.g1companion.core.G1Event.TouchpadDoubleTap) {
                    lastLeftDoubleTapMs = System.currentTimeMillis()
                }
                if (glassesIdleOrInCase) {
                    Log.d("G1Shortcuts", "Ignored Left event=$event (glasses not worn / in case)")
                    return@collect
                }
                ShortcutTriggerMapper.fromLeftEvent(event)?.let { trigger ->
                    // The dashboard owns head-up tilt (both 0xF5-02 HeadUp and 0xF5-1E OpenDashboard):
                    // looking up must never also fire a shortcut (it was launching Companion AI
                    // and blocking Dashboard widgets like Map on look-up).
                    val ownedByDashboard = trigger == G1ShortcutTrigger.HEAD_UP_TILT
                    if (!ownedByDashboard &&
                        settingsViewModel.actionFor(trigger) != G1ShortcutAction.NONE
                    ) {
                        Log.i("G1Shortcuts", "Left stem event=$event -> $trigger")
                        dispatchShortcut(trigger)
                    }
                }
            }
        }

        launch {
            // Re-apply the dashboard layout whenever the lens opens it on tilt, otherwise the
            // glasses keep whatever layout they last used (they do not query us for it).
            repository.isConnected.flatMapLatest { connected ->
                if (connected) repository.connectedG1?.leftDeviceEvents ?: emptyFlow() else emptyFlow()
            }.collect { event ->
                if (event is com.jstar.g1companion.core.G1Event.OpenDashboard) {
                    android.util.Log.d("G1Dashboard", "Head-up tilt")
                    headUpNewsController.onHeadUp()
                }
            }
        }

        launch {
            repository.isConnected.flatMapLatest { connected ->
                if (connected) repository.connectedG1?.rightDeviceEvents ?: emptyFlow() else emptyFlow()
            }.collect { event ->
                if (updateWearOrCaseState(event)) return@collect
                if (glassesIdleOrInCase) {
                    Log.d("G1Shortcuts", "Ignored Right event=$event (glasses not worn / in case)")
                    return@collect
                }
                if (event is com.jstar.g1companion.core.G1Event.TouchpadDoubleTap) {
                    // G1 firmware sends paired L (0xF5 0x00) + R (0xF5 0x00) ~1s apart on idle/display-sleep
                    // when sitting in the case; ignore so it never kills phone-mic recording!
                    val sinceLeft = System.currentTimeMillis() - lastLeftDoubleTapMs
                    if (sinceLeft in 0L..2_500L) {
                        Log.i("G1Shortcuts", "Ignored paired L+R 0xF5-00 firmware idle-exit (${sinceLeft}ms after L)")
                        return@collect
                    }
                    val sinceModeStart = System.currentTimeMillis() - repository.displayManager.lastNativeModeStartMs
                    if (sinceModeStart in 0L..1_500L) {
                        Log.i("G1Shortcuts", "Ignored firmware mode-entry 0xF5-00 (${sinceModeStart}ms after mode start)")
                        return@collect
                    }
                }
                if (event is com.jstar.g1companion.core.G1Event.CloseDashboard) {
                    headUpNewsController.onHeadDown()
                    // When lowering head after a Head-Up shortcut or settling after a Left triple-tap,
// G1's CloseDashboard (0x1F) can clear the Left eye re-assert active HUD 150ms later!
                    val sinceLaunch = System.currentTimeMillis() - lastHudLaunchMs
                    if (sinceLaunch in 1L..6_000L) {
                        lastHudLaunchMs = 0L
                        delay(150L)
                        shortcutMutex.withLock { reassertActiveHud() }
                    }
                    return@collect
                }
                ShortcutTriggerMapper.fromRightEvent(event)?.let { trigger ->
                    dispatchShortcut(trigger)
                }
            }
        }

        // Execute AI Assistant tool calls (navigation, live translation, transcribe)
        launch {
            aiAssistantViewModel.toolActions.collect { toolCall ->
                shortcutMutex.withLock {
                    Log.i("G1Shortcuts", "Executing AI tool call: $toolCall")
                    when (toolCall) {
                        is AIToolCall.StartNavigation -> {
                            // Release AI HUD + heartbeat cleanly so G1 Navigate (0x0A) gets uncontested display control
                            if (aiAssistantViewModel.liveTranscriptionController.isListening.value) {
                                aiAssistantViewModel.stopSession()
                                delay(250L)
                            }
                            if (liveTranslationViewModel.liveTranscriptionController.isListening.value) {
                                liveTranslationViewModel.stopLiveTranscription()
                            }
                            if (liveTranscriptionViewModel.liveTranscriptionController.isListening.value) {
                                liveTranscriptionViewModel.stopLiveTranscription()
                            }
                            navigateViewModel.startGoogleMapsNavigation(
                                destination = toolCall.destination,
                                travelMode = toolCall.mode,
                                mapsUrl = toolCall.mapsUrl
                            )
                        }
                        is AIToolCall.FindPlace, is AIToolCall.SearchWeb -> Unit // Handled directly inside AIAssistantViewModel
                        is AIToolCall.OpenLiveTranslation -> {
                            if (aiAssistantViewModel.liveTranscriptionController.isListening.value) {
                                aiAssistantViewModel.stopSession()
                                delay(200L)
                            }
                            if (liveTranscriptionViewModel.liveTranscriptionController.isListening.value) {
                                liveTranscriptionViewModel.stopLiveTranscription()
                            }
                            val supported = settingsViewModel.supportedLanguages
                            AIToolRegistry.resolveLanguageCode(toolCall.sourceLanguage, supported)?.let { src ->
                                settingsViewModel.setSourceLanguage(src)
                            }
                            AIToolRegistry.resolveLanguageCode(toolCall.targetLanguage, supported)?.let { tgt ->
                                settingsViewModel.setTargetLanguage(tgt)
                            }
                            navController.navigate(Screen.UiTranslate.route) {
                                launchSingleTop = true
                            }
                            if (!liveTranslationViewModel.liveTranscriptionController.isListening.value) {
                                liveTranslationViewModel.startLiveTranscription()
                            }
                        }
                        is AIToolCall.OpenTranscribe -> {
                            if (aiAssistantViewModel.liveTranscriptionController.isListening.value) {
                                aiAssistantViewModel.stopSession()
                                delay(200L)
                            }
                            if (liveTranslationViewModel.liveTranscriptionController.isListening.value) {
                                liveTranslationViewModel.stopLiveTranscription()
                            }
                            navController.navigate(Screen.UiTranscribe.route) {
                                launchSingleTop = true
                            }
                            if (!liveTranscriptionViewModel.liveTranscriptionController.isListening.value) {
                                liveTranscriptionViewModel.startLiveTranscription()
                            }
                        }
                    }
                }
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        // Connect as soon as Bluetooth is allowed; the microphone is only needed when a feature runs.
        val bluetoothReady = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions[Manifest.permission.BLUETOOTH_SCAN] == true &&
                permissions[Manifest.permission.BLUETOOTH_CONNECT] == true
        } else {
            permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true
        }
        if (bluetoothReady) {
            connectionViewModel.connectToGlasses()
        }
    }

    LaunchedEffect(Unit) {
        val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.addAll(
                listOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_ADVERTISE
                )
            )
        } else {
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        permissionLauncher.launch(permissions.toTypedArray())
    }

    // One palette application for the whole app. Each screen still wraps itself in G1Theme (that is
    // now a cheap no-op), but this guarantees the Material scheme is established even for routes
    // that forget it and keeps the palette stable while two screens are composed during a transition.
    com.jstar.g1companion.ui2.theme.G1Theme {
        NavHost(navController = navController, startDestination = Screen.UiSplash.route) {
        composable(Screen.UiSplash.route) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            com.jstar.g1companion.ui2.screens.G1SplashScreen(
                onReady = {
                    if (pendingBenchmark != null) {
                        navController.navigate(Screen.AudioBenchmark.route) {
                            popUpTo(Screen.UiSplash.route) { inclusive = true }
                        }
                    } else if (deepLinkRoute == null) {
                        val onboarded = com.jstar.g1companion.ui2.data.UiPrefs(ctx).onboarded
                        navController.navigate(
                            if (onboarded) Screen.UiHome.route else Screen.UiOnboarding.route
                        ) {
                            popUpTo(Screen.UiSplash.route) { inclusive = true }
                        }
                    }
                }
            )
        }
        composable(Screen.UiOnboarding.route) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            com.jstar.g1companion.ui2.screens.G1OnboardingScreen(
                onDone = {
                    com.jstar.g1companion.ui2.data.UiPrefs(ctx).onboarded = true
                    navController.navigate(Screen.UiConnectGuide.route) {
                        popUpTo(Screen.UiOnboarding.route) { inclusive = true }
                    }
                },
                onSkip = {
                    com.jstar.g1companion.ui2.data.UiPrefs(ctx).onboarded = true
                    navController.navigate(Screen.UiHome.route) {
                        popUpTo(Screen.UiOnboarding.route) { inclusive = true }
                    }
                }
            )
        }
        composable(Screen.UiConnectGuide.route) {
            val connected by connectionViewModel.isConnected.collectAsState()
            val connecting by connectionViewModel.isConnecting.collectAsState()
            // Like the official app: entering the guide starts hunting for the stems immediately.
            androidx.compose.runtime.LaunchedEffect(Unit) {
                if (!connected && !connecting) connectionViewModel.connectToGlasses()
            }
            val stemsState = androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(
                    emptyList<com.jstar.g1companion.core.G1DiscoveredStem>()
                )
            }
            androidx.compose.runtime.LaunchedEffect(connected) {
                if (!connected) {
                    repository.discoverStems(12.seconds).collect { stemsState.value = it }
                }
            }
            com.jstar.g1companion.ui2.screens.G1ConnectGuideScreen(
                isConnected = connected,
                isConnecting = connecting,
                deviceName = connectionViewModel.currentG1?.name,
                stems = stemsState.value,
                onConnect = { connectionViewModel.connectToGlasses() },
                onContinue = {
                    navController.navigate(Screen.UiHome.route) {
                        popUpTo(Screen.UiConnectGuide.route) { inclusive = true }
                    }
                },
                onBack = { navController.popBackStack() },
                onSkip = {
                    navController.navigate(Screen.UiHome.route) {
                        popUpTo(Screen.UiConnectGuide.route) { inclusive = true }
                    }
                }
            )
        }
        composable(Screen.UiHome.route) {
            val connected by connectionViewModel.isConnected.collectAsState()
            val connecting by connectionViewModel.isConnecting.collectAsState()
            // Keep trying to take the stems over from the official app after a failed attempt.
            androidx.compose.runtime.LaunchedEffect(connected, connecting) {
                if (!connected && !connecting) {
                    delay(15_000)
                    connectionViewModel.connectToGlasses()
                }
            }
            val glasses by repository.glassesState.collectAsState()
            val silentVm: DeviceSettingsViewModel = deviceSettingsViewModel
            val silentMode by silentVm.isSilentMode.collectAsState()
            val brightnessLevel by silentVm.brightnessLevel.collectAsState()
            val isAutoBrightness by silentVm.isAutoBrightness.collectAsState()
            androidx.compose.runtime.LaunchedEffect(connected) {
                if (connected) {
                    silentVm.fetchSilentMode()
                    silentVm.fetchBrightness()
                }
            }
            val hudMapBitmap by navigateViewModel.miniMapPreview.collectAsState()
            val navCue by navigateViewModel.currentCue.collectAsState()
            val ownNavigating by navigateViewModel.isOwnNavigating.collectAsState()
            // Own navigation (OSRM) is a live route too: leaving it out of this check killed GPS on
            // Home and blanked the dashboard map mid-route.
            val isNavigating = navCue != null || ownNavigating
            val homeTelemetry by repository.telemetry.collectAsState()
            // The dashboard only carries a map while a route is live; idle Home stays off GPS.
            androidx.compose.runtime.LaunchedEffect(connected, isNavigating) {
                if (connected && isNavigating) {
                    navigateViewModel.startMapPreview()
                } else {
                    navigateViewModel.stopMapPreview()
                }
            }
            val homeCtx = androidx.compose.ui.platform.LocalContext.current
            val homeUiPrefs = androidx.compose.runtime.remember {
                com.jstar.g1companion.ui2.data.UiPrefs(homeCtx)
            }
            var showOfflineModelsOffer by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(false)
            }
            androidx.compose.runtime.LaunchedEffect(connected) {
                if (connected && !homeUiPrefs.offlineModelsPromptShown) {
                    val hasMissing = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.jstar.g1companion.download.ModelDownloader(homeCtx).findNextMissingModelIndex() != -1
                    }
                    if (hasMissing) {
                        showOfflineModelsOffer = true
                    } else {
                        homeUiPrefs.offlineModelsPromptShown = true
                    }
                }
            }
            val isDeveloper by settingsViewModel.developerMode.collectAsState()
            com.jstar.g1companion.ui2.screens.G1HomeScreen(
                isConnected = connected,
                isConnecting = connecting,
                batteryPercent = if (connected) glasses?.batteryPercentage else null,
                hudMap = if (isNavigating) hudMapBitmap?.asImageBitmap() else null,
                isNavigating = isNavigating,
                glassesInCase = homeTelemetry.worn != true &&
                    (homeTelemetry.lidOpen != null || homeTelemetry.caseBatteryPercent != null),
                onOpenMyGlasses = {
                    navController.navigate(
                        if (connected) Screen.UiMyG1.route else Screen.UiConnectGuide.route
                    )
                },
                onOpenTranslate = { navController.navigate(Screen.UiTranslate.route) },
                onOpenTranscribe = { navController.navigate(Screen.UiTranscribe.route) },
                onOpenAssistant = { navController.navigate(Screen.UiAssistant.route) },
                onOpenNavigate = { navController.navigate(Screen.UiNavigate.route) },
                onOpenTeleprompt = { navController.navigate(Screen.UiTeleprompt.route) },
                onOpenSettings = { navController.navigate(Screen.UiSettings.route) },
                onOpenShortcuts = { navController.navigate(Screen.UiTouchBar.route) },
                onOpenBrightness = { navController.navigate(Screen.UiBrightness.route) },
                onOpenDashboard = { navController.navigate(Screen.UiDashboardSettings.route) },
                brightnessLevel = brightnessLevel,
                isAutoBrightness = isAutoBrightness,
                isSilentMode = silentMode,
                onToggleSilentMode = { silentVm.setSilentMode(!silentMode) },
                onOpenQuickNote = { navController.navigate(Screen.UiQuickNote.route) },
                onOpenTextTranslate = { navController.navigate(Screen.UiTextTranslate.route) },
                onOpenWalkieTalkie = { navController.navigate(Screen.UiWalkieTalkie.route) },
                onOpenAudioLab = { navController.navigate(Screen.AudioBenchmark.route) },
                developerMode = isDeveloper
            )
            if (showOfflineModelsOffer) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = {
                        homeUiPrefs.offlineModelsPromptShown = true
                        showOfflineModelsOffer = false
                    },
                    containerColor = com.jstar.g1companion.ui2.theme.G1Colors.Surface,
                    titleContentColor = com.jstar.g1companion.ui2.theme.G1Colors.TextBright,
                    textContentColor = com.jstar.g1companion.ui2.theme.G1Colors.TextDim,
                    title = {
                        androidx.compose.material3.Text("Download offline models?")
                    },
                    text = {
                        androidx.compose.material3.Text(
                            "G1 Companion defaults to Native speech recognition, offline ONNX " +
                                "models for translation (plus offline Thai & English speech), and " +
                                "Local LFM2-1.2B for the AI Assistant. Download all offline models " +
                                "now (~2.5 GB, Wi-Fi recommended)? You can also manage them anytime " +
                                "in Settings \u2192 Speech Models."
                        )
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(
                            onClick = {
                                homeUiPrefs.offlineModelsPromptShown = true
                                showOfflineModelsOffer = false
                                com.jstar.g1companion.download.ModelDownloader(homeCtx).startAllOnnxDownloads()
                                navController.navigate(Screen.UiModels.route)
                            }
                        ) {
                            androidx.compose.material3.Text(
                                "Download all",
                                color = com.jstar.g1companion.ui2.theme.G1Colors.Accent
                            )
                        }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(
                            onClick = {
                                homeUiPrefs.offlineModelsPromptShown = true
                                showOfflineModelsOffer = false
                            }
                        ) {
                            androidx.compose.material3.Text(
                                "Not now",
                                color = com.jstar.g1companion.ui2.theme.G1Colors.TextDim
                            )
                        }
                    }
                )
            }
        }
        composable(Screen.UiTranscribe.route) {
            val micSource by settingsViewModel.audioSource.collectAsState()
            com.jstar.g1companion.ui2.screens.G1TranscribeRoute(
                transcription = liveTranscriptionViewModel,
                onBack = { navController.popBackStack() },
                onOpenSettings = {
                    navController.navigate(Screen.UiTranscribeSettings.route)
                },
                micLabel = com.jstar.g1companion.ui2.screens.micSourceLabel(micSource),
                onOpenMic = { navController.navigate(Screen.UiTranscribeMic.route) }
            )
        }
        composable(Screen.UiTheme.route) {
            val mode by settingsViewModel.themeMode.collectAsState()
            com.jstar.g1companion.ui2.screens.G1ThemeSettingsScreen(
                selectedMode = mode,
                onSelect = { settingsViewModel.setThemeMode(it) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiNotification.route) {
            val notifVm: DeviceSettingsViewModel = deviceSettingsViewModel
            val notifCtx = androidx.compose.ui.platform.LocalContext.current
            val connected by connectionViewModel.isConnected.collectAsState()
            val autoDisplay by notifVm.isNotificationAutoDisplay.collectAsState()
            val timeout by notifVm.notificationTimeoutSeconds.collectAsState()
            val loading by notifVm.isLoading.collectAsState()
            val status by notifVm.statusMessage.collectAsState()
            // Re-read the permission/prefs state whenever the screen resumes: the user leaves to
            // grant notification access and comes straight back, and the remembered state used to
            // keep claiming "no access".
            val resumeTick = rememberResumeTick()
            val categoryState = androidx.compose.runtime.remember(resumeTick) {
                androidx.compose.runtime.mutableStateOf(
                    com.jstar.g1companion.notification.NotificationCategoryBucket.allWireValues -
                        com.jstar.g1companion.notification.NotificationCategoryPrefs.disabled(notifCtx)
                )
            }
            val mirrorState = androidx.compose.runtime.remember(resumeTick) {
                androidx.compose.runtime.mutableStateOf(
                    com.jstar.g1companion.notification.NotificationMirrorPrefs.isEnabled(notifCtx)
                )
            }
            val accessState = androidx.compose.runtime.remember(resumeTick) {
                androidx.compose.runtime.mutableStateOf(
                    com.jstar.g1companion.notification.NotificationMirrorPrefs.hasListenerAccess(notifCtx)
                )
            }
            com.jstar.g1companion.ui2.screens.G1NotificationSettingsScreen(
                isConnected = connected,
                autoDisplay = autoDisplay,
                timeoutSeconds = timeout,
                isLoading = loading,
                statusMessage = status,
                mirrorEnabled = mirrorState.value,
                hasListenerAccess = accessState.value,
                onSetAutoDisplay = { notifVm.setNotificationAutoDisplay(it) },
                onSetTimeout = {
                    notifVm.setNotificationTimeoutSeconds(it)
                    com.jstar.g1companion.notification.NotificationMirrorPrefs
                        .setTimeoutSeconds(notifCtx, it)
                },
                onSetMirror = { enabled ->
                    com.jstar.g1companion.notification.NotificationMirrorPrefs.setEnabled(notifCtx, enabled)
                    mirrorState.value = enabled
                },
                enabledCategories = categoryState.value,
                onToggleCategory = { bucket, enabled ->
                    com.jstar.g1companion.notification.NotificationCategoryPrefs
                        .setEnabled(notifCtx, bucket, enabled)
                    categoryState.value =
                        com.jstar.g1companion.notification.NotificationCategoryBucket.allWireValues -
                        com.jstar.g1companion.notification.NotificationCategoryPrefs.disabled(notifCtx)
                },
                onOpenAppFilter = { navController.navigate(Screen.UiNotifApps.route) },
                onOpenListenerSettings = {
                    runCatching {
                        notifCtx.startActivity(
                            android.content.Intent(
                                android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
                            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                    accessState.value =
                        com.jstar.g1companion.notification.NotificationMirrorPrefs.hasListenerAccess(notifCtx)
                },
                onSendTest = {
                    notifVm.clearStatusMessage()
                    notifVm.sendTestNotification()
                },
                onClearTest = { notifVm.clearTestNotification() },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiTeleprompt.route) {
            val tpConnected by connectionViewModel.isConnected.collectAsState()
            com.jstar.g1companion.ui2.screens.G1TelepromptRoute(
                g1Provider = { connectionViewModel.currentG1 },
                isConnected = tpConnected,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiMicTest.route) {
            val micVm = voiceNotesViewModel
            val recording by micVm.micLoopbackController.isRecording.collectAsState()
            val amplitude by micVm.micLoopbackController.amplitude.collectAsState()
            val detections by micVm.detectedEvents.collectAsState()
            val sourceState = androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(micVm.micLoopbackController.activeSource)
            }
            val filesBefore = androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(emptySet<String>())
            }
            val micScope = androidx.compose.runtime.rememberCoroutineScope()
            com.jstar.g1companion.ui2.screens.G1MicTestScreen(
                sourceLabel = when (sourceState.value) {
                    com.jstar.g1companion.service.MicLoopbackController.AudioSource.GLASSES -> "G1 Glasses"
                    com.jstar.g1companion.service.MicLoopbackController.AudioSource.BLUETOOTH -> "Bluetooth"
                    else -> "Phone"
                },
                isRecording = recording,
                amplitude = amplitude,
                detectedEvents = detections,
                onStart = {
                    sourceState.value = micVm.micLoopbackController.activeSource
                    filesBefore.value = micVm.voiceNotes.value.map { it.file.absolutePath }.toSet()
                    micVm.startMicRecording()
                },
                onStop = {
                    micVm.stopMicRecording()
                    // The recorder finishes asynchronously; wait before discarding the test file so it
                    // never appears in Quick Note.
                    micScope.launch {
                        kotlinx.coroutines.delay(1_500)
                        micVm.refreshVoiceNotes()
                        micVm.voiceNotes.value
                            .filterNot { it.file.absolutePath in filesBefore.value }
                            .forEach { micVm.deleteNote(it) }
                    }
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiNotifApps.route) {
            val appsCtx = androidx.compose.ui.platform.LocalContext.current
            val appsState = androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(reloadNotifApps(appsCtx))
            }
            com.jstar.g1companion.ui2.screens.G1NotifAppsScreen(
                apps = appsState.value,
                onToggle = { pkg, allowed ->
                    com.jstar.g1companion.notification.NotificationAppFilter.setBlocked(appsCtx, pkg, !allowed)
                    appsState.value = reloadNotifApps(appsCtx)
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiEventLog.route) {
            val eventVm: EventMonitorViewModel = eventMonitorViewModel
            val events by eventVm.events.collectAsState()
            val evConnected by connectionViewModel.isConnected.collectAsState()
            com.jstar.g1companion.ui2.screens.G1EventLogScreen(
                rows = events.map { logged ->
                    com.jstar.g1companion.ui2.screens.G1LogRow(
                        time = logged.timestamp,
                        name = logged.event.javaClass.simpleName
                    )
                },
                isConnected = evConnected,
                onClear = { eventVm.clearLogs() },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiTextTranslate.route) {
            val textVm: TextTranslationViewModel = viewModel(factory = factory)
            com.jstar.g1companion.ui2.screens.G1TextTranslateScreen(
                inputText = textVm.inputText,
                outputText = textVm.outputText,
                sourceCode = textVm.sourceLanguage.code.substringBefore('_'),
                targetCode = textVm.targetLanguage.code.substringBefore('_'),
                sourceName = com.jstar.g1companion.ui2.screens.languageLabel(textVm.sourceLanguage.code),
                targetName = com.jstar.g1companion.ui2.screens.languageLabel(textVm.targetLanguage.code),
                onPickSource = { code ->
                    textVm.sourceLanguage = com.jstar.g1companion.translator.CustomLocale(code)
                },
                onPickTarget = { code ->
                    textVm.targetLanguage = com.jstar.g1companion.translator.CustomLocale(code)
                },
                isTranslating = textVm.isTranslating,
                isInitialized = textVm.isInitialized,
                isLoadingModel = textVm.isLoadingModel,
                isSpeaking = textVm.isSpeaking.collectAsState().value,
                errorMessage = textVm.errorMessage,
                onInputChange = { textVm.inputText = it },
                onTranslate = { textVm.translate() },
                onSwap = {
                    val src = textVm.sourceLanguage
                    textVm.sourceLanguage = textVm.targetLanguage
                    textVm.targetLanguage = src
                },
                onSpeak = { textVm.speakOutputText() },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiNoteDetailLatest.route) {
            val latest by voiceNotesViewModel.voiceNotes.collectAsState()
            val first = latest.firstOrNull()
            androidx.compose.runtime.LaunchedEffect(first) {
                if (first != null) {
                    navController.navigate(
                        Screen.UiNoteDetail.route(com.jstar.g1companion.viewmodel.noteStableId(first))
                    ) {
                        // Drop the redirect route: otherwise Back returns here and immediately
                        // navigates forward again, trapping the user in the detail screen.
                        popUpTo(Screen.UiNoteDetailLatest.route) { inclusive = true }
                        launchSingleTop = true
                    }
                } else {
                    // Nothing to show (no notes yet, or the last one was deleted): leave the redirect
                    // route instead of leaving the user on a blank holder that never resolves.
                    navController.popBackStack()
                }
            }
        }
        composable(
            route = Screen.UiNoteDetail.route,
            arguments = listOf(androidx.navigation.navArgument("noteId") {
                type = androidx.navigation.NavType.LongType
            })
        ) { entry ->
            val noteId = entry.arguments?.getLong("noteId") ?: 0L
            val noteVm = voiceNotesViewModel
            val allNotes by noteVm.voiceNotes.collectAsState()
            val playingNote by noteVm.currentPlayingNote.collectAsState()
            val isPlaying by noteVm.isPlaying.collectAsState()
            val position by noteVm.playbackPosition.collectAsState()
            val transcriptsByPath by noteVm.transcripts.collectAsState()
            val transcribing by noteVm.transcribing.collectAsState()
            val noteCtx = androidx.compose.ui.platform.LocalContext.current
            val noteConnected by connectionViewModel.isConnected.collectAsState()
            val noteScope = androidx.compose.runtime.rememberCoroutineScope()
            val note = allNotes.firstOrNull { com.jstar.g1companion.viewmodel.noteStableId(it) == noteId }
            if (note == null) {
                androidx.compose.runtime.LaunchedEffect(Unit) { navController.popBackStack() }
            } else {
                com.jstar.g1companion.ui2.screens.G1NoteDetailScreen(
                    name = com.jstar.g1companion.ui2.data.NoteTitles
                        .fromTranscript(transcriptsByPath[note.file.name].orEmpty())
                        ?: if (note.name.startsWith("Recording_")) "Quick note" else note.name,
                    subtitle = com.jstar.g1companion.ui2.screens.noteSubtitle(
                        com.jstar.g1companion.ui2.screens.G1NoteRow(
                            id = noteId,
                            name = note.name,
                            duration = note.duration,
                            timestampMillis = note.timestamp
                        )
                    ),
                    durationMs = note.durationMs,
                    isPlaying = isPlaying && playingNote?.file?.absolutePath == note.file.absolutePath,
                    positionMs = position,
                    onPlay = { noteVm.playNote(note) },
                    onStop = { noteVm.stopPlayback() },
                    onSeek = { noteVm.seekTo(it) },
                    onRename = { newName ->
                        noteVm.renameNote(note, newName)
                        noteVm.refreshVoiceNotes()
                    },
                    onDelete = {
                        noteVm.deleteNote(note)
                        navController.popBackStack()
                    },
                    transcript = transcriptsByPath[note.file.name],
                    isTranscribing = transcribing.contains(note.file.name),
                    canDisplay = noteConnected,
                    onTranscribe = { noteVm.transcribeNote(note) },
                    onShowOnGlasses = {
                        val text = transcriptsByPath[note.file.name]?.takeIf { it.isNotBlank() }
                        if (text != null) {
                            noteScope.launch {
                                val msgId = (System.currentTimeMillis() % 100_000L).toInt()
                                repository.sendNotification(
                                    msgId = msgId,
                                    title = "Quick Note",
                                    message = text,
                                    appIdentifier = "com.jstar.g1companion",
                                    displayName = "Quick Note"
                                )
                                kotlinx.coroutines.delay(
                                    com.jstar.g1companion.notification.NotificationMirrorPrefs
                                        .timeoutSeconds(noteCtx) * 1_000L
                                )
                                repository.clearNotification(msgId)
                            }
                        }
                    },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable(Screen.UiWalkieTalkie.route) {
            androidx.compose.runtime.DisposableEffect(Unit) {
                onDispose { walkieController.stop() }
            }
            com.jstar.g1companion.ui2.screens.G1WalkieTalkieScreen(
                controller = walkieController,
                onOpenSettings = {
                    navController.navigate(Screen.UiWalkieTalkieSettings.route)
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiWalkieTalkieSettings.route) {
            com.jstar.g1companion.ui2.screens.G1WalkieTalkieSettingsScreen(
                controller = walkieController,
                settings = settingsViewModel,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiQuickNote.route) {
            val voiceVm = voiceNotesViewModel
            val qnConnected by connectionViewModel.isConnected.collectAsState()
            com.jstar.g1companion.ui2.screens.G1QuickNoteRoute(
                voiceNotes = voiceVm,
                isConnected = qnConnected,
                onOpenNote = { navController.navigate(Screen.UiNoteDetail.route(it)) },
                onOpenSettings = { navController.navigate(Screen.UiQuickNoteSettings.route) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiModels.route) {
            val downloaderVm: DownloaderViewModel = viewModel(factory = factory)
            val statuses by downloaderVm.downloadStatuses.collectAsState()
            val downloadedPacks by settingsViewModel.downloadedMlKitLanguages.collectAsState()
            val downloadingPacks by settingsViewModel.downloadingMlKitLanguages.collectAsState()
            val packSource by settingsViewModel.sourceLanguage.collectAsState()
            val packTarget by settingsViewModel.targetLanguage.collectAsState()
            androidx.compose.runtime.LaunchedEffect(Unit) {
                settingsViewModel.refreshMlKitLanguagePacks()
            }
            val translationPacks = androidx.compose.runtime.remember(
                downloadedPacks,
                downloadingPacks,
                packSource,
                packTarget
            ) {
                val codes = linkedSetOf(packSource, packTarget)
                settingsViewModel.mlKitSupportedLanguages.forEach { (_, code) ->
                    val mlKitCode = com.jstar.g1companion.translator.MlKitLanguageMapper.toMlKitCode(code)
                    if (mlKitCode != null && mlKitCode in downloadedPacks) codes.add(code)
                }
                codes.mapNotNull { code ->
                    val mlKitCode = com.jstar.g1companion.translator.MlKitLanguageMapper.toMlKitCode(code)
                        ?: return@mapNotNull null
                    val name = settingsViewModel.supportedLanguages.entries
                        .firstOrNull { it.value == code }?.key ?: code
                    com.jstar.g1companion.ui2.screens.G1LanguagePackRow(
                        name = name,
                        appCode = code,
                        isDownloaded = mlKitCode in downloadedPacks,
                        isDownloading = mlKitCode in downloadingPacks
                    )
                }.sortedBy { it.name }
            }
            com.jstar.g1companion.ui2.screens.G1ModelsScreen(
                rows = statuses.map { status ->
                    // Offline ASR bundles read as model names; everything else keeps its file name.
                    val spec = com.jstar.g1companion.download.ZipformerModelSpec
                        .findByArchiveName(status.name)
                    com.jstar.g1companion.ui2.screens.G1ModelRow(
                        name = status.name,
                        label = spec?.modelName ?: status.name,
                        detail = status.sizeLabel ?: if (status.name == com.jstar.g1companion.assistant.Lfm3ChatProtocol.MODEL_FILE_NAME) "Local AI Assistant (~697 MB)" else status.url.substringAfterLast('/'),
                        isDownloaded = status.isDownloaded,
                        progress = status.progress,
                        isDownloading = status.status == android.app.DownloadManager.STATUS_RUNNING ||
                            status.status == android.app.DownloadManager.STATUS_PENDING
                    )
                },
                onDownload = { name ->
                    statuses.firstOrNull { it.name == name }?.let { downloaderVm.downloadSingleModel(it) }
                },
                onDownloadAll = { downloaderVm.startAllOnnxDownloads() },
                translationPacks = translationPacks,
                downloadedPackCount = downloadedPacks.size,
                onDownloadTranslationPack = { settingsViewModel.downloadMlKitLanguagePack(it) },
                onOpenAllPacks = { navController.navigate(Screen.UiTranslationPacks.route) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiApiKeys.route) {
            val key by settingsViewModel.apiKey.collectAsState()
            val deepSeekKey by settingsViewModel.deepSeekApiKey.collectAsState()
            com.jstar.g1companion.ui2.screens.G1ApiKeysScreen(
                currentKey = key,
                onSave = { settingsViewModel.setApiKey(it) },
                onBack = { navController.popBackStack() },
                deepSeekKey = deepSeekKey,
                onSaveDeepSeek = { settingsViewModel.setDeepSeekApiKey(it) }
            )
        }
        composable(Screen.UiReset.route) {
            val resetCtx = androidx.compose.ui.platform.LocalContext.current
            com.jstar.g1companion.ui2.screens.G1ResetScreen(
                onResetShortcuts = { settingsViewModel.resetShortcutsToDefaults() },
                onClearUsage = {
                    com.jstar.g1companion.ui2.data.TranslationUsageStore(resetCtx).clear()
                },
                onClearNotes = {
                    com.jstar.g1companion.ui2.data.TranscriptionNoteStore(resetCtx).clear()
                },
                onClearConversations = {
                    com.jstar.g1companion.ui2.data.AssistantHistoryStore(resetCtx).clear()
                },
                onClearTeleprompts = {
                    com.jstar.g1companion.ui2.data.TelepromptStore(resetCtx).clear()
                },
                onReplayOnboarding = {
                    com.jstar.g1companion.ui2.data.UiPrefs(resetCtx).onboarded = false
                    navController.navigate(Screen.UiSplash.route)
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiDashboardSettings.route) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val prefs = androidx.compose.runtime.remember {
                com.jstar.g1companion.dashboard.DashboardPrefs(ctx)
            }
            var config by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(prefs.load())
            }
            val dashboardScope = androidx.compose.runtime.rememberCoroutineScope()
            var layoutSeq by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(0x30)
            }
            var previewHeadline by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(headUpNewsController.peekCurrent())
            }
            var previewWeather by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(headUpNewsController.peekWeather())
            }
            var previewStock by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(headUpNewsController.peekStock())
            }
            var isLoadingNews by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(false)
            }
            var newsStatus by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf<String?>(null)
            }
            androidx.compose.runtime.LaunchedEffect(config.widget, config.newsSource, config.stockWatchlist) {
                if (config.newsEnabled && previewHeadline == null) {
                    isLoadingNews = true
                    previewHeadline = headUpNewsController.nextPreview(config.newsSource)
                    isLoadingNews = false
                } else if (config.weatherEnabled && previewWeather == null) {
                    isLoadingNews = true
                    previewWeather = headUpNewsController.fetchWeather(force = false)
                    isLoadingNews = false
                } else if (config.stocksEnabled && previewStock == null) {
                    isLoadingNews = true
                    previewStock = headUpNewsController.nextStock(config.stockWatchlist)
                    isLoadingNews = false
                }
            }
            com.jstar.g1companion.ui2.screens.G1DashboardSettingsScreen(
                config = config,
                previewHeadline = previewHeadline,
                previewWeather = previewWeather,
                previewStock = previewStock,
                isLoadingNews = isLoadingNews,
                widgetStatus = newsStatus,
                onChange = { updated ->
                    val modeChanged = updated.mode != config.mode
                    val sourceChanged = updated.newsSource != config.newsSource
                    val watchlistChanged = updated.stockWatchlist != config.stockWatchlist
                    val widgetChanged = updated.widget != config.widget
                    val rotationChanged = updated.newsRotation != config.newsRotation
                    val newsEnabledNow = updated.newsEnabled && !config.newsEnabled
                    val weatherEnabledNow = updated.weatherEnabled && !config.weatherEnabled
                    val stocksEnabledNow = updated.stocksEnabled && !config.stocksEnabled
                    config = updated
                    prefs.save(updated)
                    if (widgetChanged) newsStatus = null
                    if (rotationChanged || widgetChanged || sourceChanged || watchlistChanged) {
                        headUpNewsController.syncAutoRotate()
                    }
                    if (modeChanged) {
                        dashboardScope.launch {
                            repository.sendDashboardSettings(updated.toJson())
                            kotlinx.coroutines.delay(120)
                            repository.sendDashboardLayout(
                                com.jstar.g1companion.dashboard.DashboardLayoutFrame.build(
                                    seq = layoutSeq++,
                                    mode = updated.mode
                                )
                            )
                            if (updated.mode != com.jstar.g1companion.dashboard.DashboardDisplayMode.MINIMAL) {
                                kotlinx.coroutines.delay(80)
                                repository.sendDashboardContent(
                                    com.jstar.g1companion.dashboard.DashboardContentFrame.build(
                                        seq = layoutSeq++
                                    )
                                )
                            }
                            kotlinx.coroutines.delay(80)
                            repository.sendDashboardNudge(
                                com.jstar.g1companion.dashboard.DashboardLayoutFrame.nudge(layoutSeq++)
                            )
                        }
                    }
                    if (updated.newsEnabled && (sourceChanged || newsEnabledNow)) {
                        dashboardScope.launch {
                            isLoadingNews = true
                            newsStatus = null
                            val item = headUpNewsController.nextPreview(
                                source = updated.newsSource,
                                forceRefresh = sourceChanged
                            )
                            previewHeadline = item
                            isLoadingNews = false
                            if (item == null) {
                                newsStatus = "Could not load headlines (check internet)"
                            } else if (repository.connectedG1 != null) {
                                headUpNewsController.sendHeadlineToGlasses(item)
                            }
                        }
                    }
                    if (updated.weatherEnabled && weatherEnabledNow) {
                        dashboardScope.launch {
                            isLoadingNews = true
                            newsStatus = null
                            val snap = headUpNewsController.fetchWeather(force = false)
                            previewWeather = snap
                            isLoadingNews = false
                            if (snap == null) {
                                newsStatus = "Could not load weather (check internet)"
                            } else if (repository.connectedG1 != null) {
                                headUpNewsController.sendWeatherToGlasses(snap)
                            }
                        }
                    }
                    if (updated.stocksEnabled && (watchlistChanged || stocksEnabledNow)) {
                        dashboardScope.launch {
                            isLoadingNews = true
                            newsStatus = null
                            val quote = headUpNewsController.nextStock(
                                watchlist = updated.stockWatchlist,
                                forceRefresh = watchlistChanged
                            )
                            previewStock = quote
                            isLoadingNews = false
                            if (quote == null) {
                                newsStatus = "Could not load stock quotes (check internet)"
                            } else if (repository.connectedG1 != null) {
                                headUpNewsController.sendStockToGlasses(quote)
                            }
                        }
                    }
                },
                onNextHeadline = {
                    dashboardScope.launch {
                        isLoadingNews = true
                        newsStatus = null
                        previewHeadline = headUpNewsController.nextPreview(config.newsSource)
                        isLoadingNews = false
                        if (previewHeadline == null) {
                            newsStatus = "Could not load headlines (check internet)"
                        }
                    }
                },
                onTestNewsOnGlasses = {
                    dashboardScope.launch {
                        isLoadingNews = true
                        newsStatus = null
                        val item = headUpNewsController.nextPreview(config.newsSource)
                        previewHeadline = item
                        isLoadingNews = false
                        newsStatus = when {
                            item == null -> "Could not load headlines (check internet)"
                            repository.connectedG1 == null -> "Connect the glasses first to test"
                            headUpNewsController.sendHeadlineToGlasses(item) -> "Sent to glasses"
                            else -> "Failed to send to glasses"
                        }
                    }
                },
                onRefreshWeather = {
                    dashboardScope.launch {
                        isLoadingNews = true
                        newsStatus = null
                        val snap = headUpNewsController.fetchWeather(force = true)
                        previewWeather = snap
                        isLoadingNews = false
                        if (snap == null) {
                            newsStatus = "Could not load weather (check internet)"
                        }
                    }
                },
                onTestWeatherOnGlasses = {
                    dashboardScope.launch {
                        isLoadingNews = true
                        newsStatus = null
                        val snap = headUpNewsController.fetchWeather(force = false)
                        previewWeather = snap
                        isLoadingNews = false
                        newsStatus = when {
                            snap == null -> "Could not load weather (check internet)"
                            repository.connectedG1 == null -> "Connect the glasses first to test"
                            headUpNewsController.sendWeatherToGlasses(snap) -> "Sent weather to glasses"
                            else -> "Failed to send to glasses"
                        }
                    }
                },
                onNextStock = {
                    dashboardScope.launch {
                        isLoadingNews = true
                        newsStatus = null
                        previewStock = headUpNewsController.nextStock(config.stockWatchlist)
                        isLoadingNews = false
                        if (previewStock == null) {
                            newsStatus = "Could not load stock quotes (check internet)"
                        }
                    }
                },
                onTestStockOnGlasses = {
                    dashboardScope.launch {
                        isLoadingNews = true
                        newsStatus = null
                        val quote = headUpNewsController.nextStock(config.stockWatchlist)
                        previewStock = quote
                        isLoadingNews = false
                        newsStatus = when {
                            quote == null -> "Could not load stock quotes (check internet)"
                            repository.connectedG1 == null -> "Connect the glasses first to test"
                            headUpNewsController.sendStockToGlasses(quote) -> "Sent stock quote to glasses"
                            else -> "Failed to send to glasses"
                        }
                    }
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiDisplay.route) {
            val displayVm: DeviceSettingsViewModel = deviceSettingsViewModel
            val height by displayVm.displayHeight.collectAsState()
            val depth by displayVm.displayDepth.collectAsState()
            val connected by connectionViewModel.isConnected.collectAsState()
            val loading by displayVm.isLoading.collectAsState()
            val status by displayVm.statusMessage.collectAsState()
            androidx.compose.runtime.LaunchedEffect(Unit) { displayVm.fetchDisplaySettings() }
            com.jstar.g1companion.ui2.screens.G1DisplaySettingsScreen(
                height = height,
                depth = depth,
                isConnected = connected,
                isLoading = loading,
                statusMessage = status,
                onSetHeight = { displayVm.setDisplayHeight(it) },
                onSetDepth = { displayVm.setDisplayDepth(it) },
                onPreview = { displayVm.startDisplayPreview() },
                onSave = { displayVm.applyDisplaySettings() },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiNavigate.route) {
            val mirror by navigateViewModel.isMapsMirrorEnabled.collectAsState()
            val notifAccess by navigateViewModel.hasNotificationAccess.collectAsState()
            val accessibility by navigateViewModel.hasAccessibilityAccess.collectAsState()
            val mapStatus by navigateViewModel.mapStatus.collectAsState()
            val miniMap by navigateViewModel.miniMapPreview.collectAsState()
            val cue by navigateViewModel.currentCue.collectAsState()
            val ownNavigating by navigateViewModel.isOwnNavigating.collectAsState()
            val ownNavStatus by navigateViewModel.ownNavStatus.collectAsState()
            val ownCue by navigateViewModel.ownCue.collectAsState()
            val detectedDestination by navigateViewModel.googleDestination.collectAsState()
            val googleAddress by navigateViewModel.googleDestinationAddress.collectAsState()
            val resolvedDestinationAddress by navigateViewModel.ownDestinationAddress.collectAsState()
            val suggestions by navigateViewModel.destinationSuggestions.collectAsState()
            val searchingSuggestions by navigateViewModel.isSearchingDestinations.collectAsState()
            val drivingZoom by navigateViewModel.isDrivingZoom.collectAsState()
            val heading by navigateViewModel.headingDegrees.collectAsState()
            val status by navigateViewModel.statusText.collectAsState()
            val navCtx = androidx.compose.ui.platform.LocalContext.current
            val returnedFromNavigationSettings =
                androidx.compose.runtime.remember {
                    navigateViewModel.consumeReturnFromNavigationSettings() ||
                        navigateViewModel.hasActiveNavigation()
                }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                if (!returnedFromNavigationSettings) {
                    navigateViewModel.resetForFreshNavigation()
                }
            }
            val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
            ) { granted ->
                if (granted.values.any { it }) navigateViewModel.startMapPreview()
            }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                val hasLocation = androidx.core.content.ContextCompat.checkSelfPermission(
                    navCtx,
                    android.Manifest.permission.ACCESS_FINE_LOCATION
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (!hasLocation) {
                    permissionLauncher.launch(
                        arrayOf(
                            android.Manifest.permission.ACCESS_FINE_LOCATION,
                            android.Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    )
                }
            }
            val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
            androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
                navigateViewModel.startMapPreview()
                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    when (event) {
                        androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                            navigateViewModel.refreshNotificationAccess()
                            navigateViewModel.startMapPreview()
                        }
                        androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> {
                            // Keep GPS/IMU alive only while a route is actually running. Gating on
                            // the persistent Maps Mirror preference kept the 16 Hz rotation sensor
                            // and GPS running with the screen gone and no navigation at all.
                            if (!navigateViewModel.hasActiveNavigation()) {
                                navigateViewModel.stopMapPreview()
                            }
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                    if (!navigateViewModel.hasActiveNavigation()) {
                        navigateViewModel.stopMapPreview()
                    }
                }
            }
            com.jstar.g1companion.ui2.screens.G1NavigateScreen(
                mapStatus = mapStatus,
                miniMap = miniMap,
                cue = if (ownNavigating) ownCue else cue,
                statusText = status,
                isOwnNavigating = ownNavigating,
                ownNavStatus = ownNavStatus,
                detectedDestination = googleAddress ?: detectedDestination,
                resolvedDestinationAddress = resolvedDestinationAddress,
                suggestions = suggestions,
                isSearchingSuggestions = searchingSuggestions,
                onQueryChange = { navigateViewModel.searchDestinations(it) },
                onSelectSuggestion = { navigateViewModel.selectDestination(it) },
                onClearSuggestions = { navigateViewModel.clearDestinationSuggestions() },
                onStartOwnNavigation = { navigateViewModel.startOwnNavigation(it) },
                onStopOwnNavigation = { navigateViewModel.stopOwnNavigation() },
                onClearDestination = { navigateViewModel.resetForFreshNavigation() },
                onOpenSettings = {
                    navigateViewModel.markNavigationSettingsOpened()
                    navController.navigate(Screen.UiNavigationSettings.route)
                },
                freshStart = !returnedFromNavigationSettings,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiNavigationSettings.route) {
            val mirror by navigateViewModel.isMapsMirrorEnabled.collectAsState()
            val notifAccess by navigateViewModel.hasNotificationAccess.collectAsState()
            val accessibility by navigateViewModel.hasAccessibilityAccess.collectAsState()
            val drivingZoom by navigateViewModel.isDrivingZoom.collectAsState()
            val heading by navigateViewModel.headingDegrees.collectAsState()
            val status by navigateViewModel.statusText.collectAsState()
            // The user taps "open notification access"/"accessibility", grants it and comes back;
            // without this the screen kept showing "not granted".
            val resumeTick = rememberResumeTick()
            androidx.compose.runtime.LaunchedEffect(resumeTick) {
                navigateViewModel.refreshNotificationAccess()
            }
            com.jstar.g1companion.ui2.screens.G1NavigationSettingsScreen(
                isMirrorEnabled = mirror,
                hasNotificationAccess = notifAccess,
                hasAccessibilityAccess = accessibility,
                isDrivingZoom = drivingZoom,
                headingDegrees = heading,
                statusText = status,
                onToggleMirror = { navigateViewModel.setMapsMirrorEnabled(it) },
                onToggleZoom = { navigateViewModel.toggleZoomMode() },
                onOpenNotificationAccess = { navigateViewModel.openNotificationAccessSettings() },
                onOpenAccessibility = { navigateViewModel.openAccessibilitySettings() },
                onOpenMaps = { navigateViewModel.openGoogleMaps() },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiBrightness.route) {
            val brightnessVm: DeviceSettingsViewModel = deviceSettingsViewModel
            val level by brightnessVm.brightnessLevel.collectAsState()
            val auto by brightnessVm.isAutoBrightness.collectAsState()
            val connected by connectionViewModel.isConnected.collectAsState()
            androidx.compose.runtime.LaunchedEffect(Unit) { brightnessVm.fetchBrightness() }
            com.jstar.g1companion.ui2.screens.G1BrightnessScreen(
                level = level,
                isAuto = auto,
                isConnected = connected,
                onSetLevel = { brightnessVm.setBrightnessLevel(it) },
                onSetAuto = { brightnessVm.setAutoBrightness(it) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiAssistantChat.route) {
            // Debug hook: db shell am start ... --es assistant_ask "<question>" asks the assistant
            // as if the text had been spoken, so the tool path can be exercised without a microphone.
            if (com.jstar.g1companion.BuildConfig.DEBUG) {
                val askCtx = androidx.compose.ui.platform.LocalContext.current
                val askText = androidx.compose.runtime.remember {
                    (askCtx as? android.app.Activity)?.intent?.getStringExtra("assistant_ask")
                }
                androidx.compose.runtime.LaunchedEffect(askText) {
                    if (!askText.isNullOrBlank()) aiAssistantViewModel.askText(askText)
                }
            }
            com.jstar.g1companion.ui2.screens.G1AssistantChatRoute(
                aiAssistant = aiAssistantViewModel,
                onBack = { navController.popBackStack() },
                onOpenApiKeys = { navController.navigate(Screen.UiApiKeys.route) },
                onOpenSettings = { navController.navigate(Screen.UiAssistantSettings.route) }
            )
        }
        composable(Screen.UiAssistant.route) {
            com.jstar.g1companion.ui2.screens.G1AssistantRoute(
                aiAssistant = aiAssistantViewModel,
                onOpenChat = { navController.navigate(Screen.UiAssistantChat.route) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiAssistantSettings.route) {
            val model by aiAssistantViewModel.selectedModel.collectAsState()
            val whisperModel by settingsViewModel.whisperModel.collectAsState()
            val liveSource by settingsViewModel.liveTranslationSource.collectAsState()
            val assistantLanguage by settingsViewModel.assistantLanguage.collectAsState()
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val store = androidx.compose.runtime.remember { com.jstar.g1companion.ui2.data.AssistantHistoryStore(ctx) }
            var historyCount by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(store.all().size)
            }
            val aiTeleprompterSpeed by settingsViewModel.aiTeleprompterSpeed.collectAsState()
            val whisperStatus = androidx.compose.runtime.remember(whisperModel) {
                val spec = com.jstar.g1companion.download.ZipformerModelSpec.findByModelName(whisperModel)
                when {
                    spec == null -> null
                    com.jstar.g1companion.download.ZipformerModelSpec.isDownloaded(ctx, spec) -> "Installed"
                    else -> "Not downloaded"
                }
            }
            val voiceInputLabel = com.jstar.g1companion.ui2.screens.G1MicSources
                .firstOrNull { it.first == liveSource.name }?.second ?: "Phone"
            var pickingTeleprompterSpeed by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(false)
            }
            if (pickingTeleprompterSpeed) {
                com.jstar.g1companion.ui2.screens.G1SingleSelectScreen(
                    title = "Teleprompter speed",
                    options = settingsViewModel.aiTeleprompterSpeedOptions(),
                    selected = settingsViewModel.aiTeleprompterSpeedLabel(aiTeleprompterSpeed),
                    onSelect = { label ->
                        settingsViewModel.aiTeleprompterSpeedForLabel(label)?.let {
                            settingsViewModel.setAiTeleprompterSpeed(it)
                        }
                        pickingTeleprompterSpeed = false
                    },
                    onBack = { pickingTeleprompterSpeed = false }
                )
            } else {
                com.jstar.g1companion.ui2.screens.G1AssistantSettingsScreen(
                    model = model,
                    transcribeModel = settingsViewModel.whisperModelLabel(whisperModel),
                    speechModelsValue = whisperStatus ?: "Manage",
                    language = settingsViewModel.assistantLanguageLabel(assistantLanguage),
                    voiceInput = voiceInputLabel,
                    teleprompterSpeed = settingsViewModel.aiTeleprompterSpeedLabel(aiTeleprompterSpeed),
                    historyCount = historyCount,
                    onModel = { navController.navigate(Screen.UiAssistantModel.route) },
                    onTranscribeModel = { navController.navigate(Screen.UiTranscribeModel.route) },
                    onSpeechModels = { navController.navigate(Screen.UiModels.route) },
                    onLanguage = { navController.navigate(Screen.UiAssistantLanguage.route) },
                    onVoiceInput = { navController.navigate(Screen.UiTranslateMic.route) },
                    onTeleprompterSpeed = { pickingTeleprompterSpeed = true },
                    onClearHistory = {
                        store.clear()
                        historyCount = 0
                    },
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable(Screen.UiAssistantLanguage.route) {
            val selectedCode by settingsViewModel.assistantLanguage.collectAsState()
            val names = settingsViewModel.assistantLanguageNamesInOrder()
            com.jstar.g1companion.ui2.screens.G1SingleSelectScreen(
                title = "Spoken language",
                options = names,
                selected = settingsViewModel.assistantLanguageLabel(selectedCode),
                onSelect = { name ->
                    settingsViewModel.assistantLanguageCodeFor(name)?.let { settingsViewModel.setAssistantLanguage(it) }
                    navController.popBackStack()
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiAssistantModel.route) {
            val model by aiAssistantViewModel.selectedModel.collectAsState()
            com.jstar.g1companion.ui2.screens.G1SingleSelectScreen(
                title = "AI Model",
                options = aiAssistantViewModel.aiModelOptions,
                selected = model,
                onSelect = {
                    aiAssistantViewModel.setModel(it)
                    navController.popBackStack()
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiQuickNoteSettings.route) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val prefs = androidx.compose.runtime.remember {
                com.jstar.g1companion.ui2.data.UiPrefs(ctx)
            }
            var autoTranscribe by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(prefs.autoTranscribeNotes)
            }
            var noteLanguage by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(prefs.quickNoteLanguage)
            }
            var noteModel by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(prefs.quickNoteAsrModel)
            }
            val transcripts by voiceNotesViewModel.transcripts.collectAsState()
            val languageLabels = settingsViewModel.supportedLanguages
            fun labelForCode(code: String): String =
                languageLabels.entries.firstOrNull { it.value == code }?.key ?: code.uppercase()
            val modelChoices = listOf(
                "Native (Android)" to "Native (Android)",
                "Offline Thai" to com.jstar.g1companion.download.ZipformerModelSpec.THAI.modelName,
                "Offline English" to com.jstar.g1companion.download.ZipformerModelSpec.ENGLISH.modelName,
                "Offline Spanish" to com.jstar.g1companion.download.ZipformerModelSpec.SPANISH.modelName,
                "Cloud Whisper" to com.jstar.g1companion.note.NoteTranscriber.MODEL_CLOUD_WHISPER
            )
            val selectedModelLabel = modelChoices.firstOrNull { it.second == noteModel }?.first
                ?: noteModel
            val lockedLanguage = SettingsViewModel.lockedSourceLanguageForModel(noteModel)
            val languageOptions = if (lockedLanguage != null) {
                listOf(labelForCode(lockedLanguage))
            } else {
                settingsViewModel.sourceLanguagesForModel(noteModel).keys.sorted()
            }
            com.jstar.g1companion.ui2.screens.G1QuickNoteSettingsScreen(
                autoTranscribe = autoTranscribe,
                transcriptCount = transcripts.size,
                languageLabel = labelForCode(noteLanguage),
                languageOptions = languageOptions,
                speechModelLabel = selectedModelLabel,
                speechModelOptions = modelChoices.map { it.first },
                onSelectLanguage = { label ->
                    val code = languageLabels[label] ?: noteLanguage
                    noteLanguage = code
                    prefs.quickNoteLanguage = code
                },
                onSelectSpeechModel = { label ->
                    val model = modelChoices.firstOrNull { it.first == label }?.second ?: noteModel
                    noteModel = model
                    prefs.quickNoteAsrModel = model
                    SettingsViewModel.lockedSourceLanguageForModel(model)?.let { locked ->
                        noteLanguage = locked
                        prefs.quickNoteLanguage = locked
                    }
                },
                onToggleAutoTranscribe = {
                    autoTranscribe = it
                    prefs.autoTranscribeNotes = it
                },
                onClearTranscripts = { voiceNotesViewModel.clearTranscripts() },
                onOpenNotes = { navController.navigate(Screen.UiQuickNote.route) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiTelepromptSettings.route) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            var settings by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(
                    com.jstar.g1companion.ui2.data.TelepromptPreferences.load(ctx)
                )
            }
            com.jstar.g1companion.ui2.screens.G1TelepromptSettingsScreen(
                settings = settings,
                wordCount = 0,
                onChange = {
                    settings = it
                    com.jstar.g1companion.ui2.data.TelepromptPreferences.save(ctx, it)
                },
                onDone = { navController.popBackStack() }
            )
        }
        composable(Screen.UiHeadUp.route) {
            val headUpVm: DeviceSettingsViewModel = deviceSettingsViewModel
            val angle by headUpVm.headUpAngle.collectAsState()
            val connected by connectionViewModel.isConnected.collectAsState()
            androidx.compose.runtime.LaunchedEffect(Unit) { headUpVm.fetchHeadUpAngle() }
            com.jstar.g1companion.ui2.screens.G1HeadUpScreen(
                angle = angle,
                isConnected = connected,
                onSetAngle = { headUpVm.setHeadUpAngle(it) },
                onSetDefault = { headUpVm.setHeadUpAngle(0) },
                onRecalibrate = { headUpVm.calibrateHeadUp(true) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiDeviceInfo.route) {
            val connected by connectionViewModel.isConnected.collectAsState()
            com.jstar.g1companion.ui2.screens.G1DeviceInfoScreen(
                isConnected = connected,
                deviceName = connectionViewModel.currentG1?.name,
                deviceId = connectionViewModel.currentG1?.id,
                appVersion = com.jstar.g1companion.BuildConfig.VERSION_NAME,
                onUnpair = { repository.disconnect() },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiTouchBar.route) {
            // Collect the map: actionFor() only reads the flow's current value without subscribing,
            // so after picking an action the row kept showing the old label until the screen was
            // recreated.
            val shortcutActions by settingsViewModel.shortcutActions.collectAsState()
            com.jstar.g1companion.ui2.screens.G1TouchBarScreen(
                actionFor = { trigger ->
                    shortcutActions[trigger] ?: trigger.defaultAction
                },
                onSetAction = { trigger, action -> settingsViewModel.setShortcutAction(trigger, action) },
                onResetDefaults = { settingsViewModel.resetShortcutsToDefaults() },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiSettings.route) {
            val settingsCtx = androidx.compose.ui.platform.LocalContext.current
            val themeMode by settingsViewModel.themeMode.collectAsState()
            com.jstar.g1companion.ui2.screens.G1SettingsRoute(
                themeLabel = com.jstar.g1companion.ui2.screens.G1ThemeOptions
                    .firstOrNull { it.first == themeMode }?.second ?: "Automatic",
                settings = settingsViewModel,
                onBack = { navController.popBackStack() },
                onOpenTranslateSettings = { navController.navigate(Screen.UiTranslateSettings.route) },
                onOpenTranscribeSettings = { navController.navigate(Screen.UiTranscribeSettings.route) },
                onOpenAssistantSettings = { navController.navigate(Screen.UiAssistantSettings.route) },
                onOpenNavigate = { navController.navigate(Screen.UiNavigate.route) },
                onOpenHeadUp = { navController.navigate(Screen.UiHeadUp.route) },
                onOpenAudioLab = { navController.navigate(Screen.AudioBenchmark.route) },
                onOpenModels = { navController.navigate(Screen.UiModels.route) },
                onOpenApiKeys = { navController.navigate(Screen.UiApiKeys.route) },
                onOpenTheme = { navController.navigate(Screen.UiTheme.route) },
                onOpenNotification = { navController.navigate(Screen.UiNotification.route) },
                onReplayIntro = {
                    com.jstar.g1companion.ui2.data.UiPrefs(settingsCtx).onboarded = false
                    navController.navigate(Screen.UiSplash.route)
                },
                onOpenGallery = { navController.navigate(Screen.UiGallery.route) },
                onOpenCompanion = { navController.navigate(Screen.UiCompanionSettings.route) },
                onOpenDisplay = { navController.navigate(Screen.UiDisplay.route) },
                onOpenReset = { navController.navigate(Screen.UiReset.route) },
                onOpenQuickNoteSettings = { navController.navigate(Screen.UiQuickNoteSettings.route) },
                onOpenShortcuts = { navController.navigate(Screen.UiTouchBar.route) },
                onOpenTelepromptSettings = { navController.navigate(Screen.UiTelepromptSettings.route) },
                onOpenBatteryOptimization = {
                    // Best-effort: some OEM ROMs do not ship the ignore-list screen, in which case
                    // the app-info page is a still-useful fallback.
                    val opened = com.jstar.g1companion.utils.SystemSettingsLauncher
                        .openBatteryOptimization(settingsCtx)
                    if (!opened) {
                        android.widget.Toast.makeText(
                            settingsCtx,
                            "Battery settings are not available on this device",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                },
                onExportDiagnostics = {
                    exportDiagnostics(
                        settingsCtx,
                        repository,
                        connectionViewModel,
                        eventMonitorViewModel,
                        settingsViewModel
                    )
                },
                appVersionLabel = com.jstar.g1companion.BuildConfig.VERSION_NAME
            )
        }
        composable(Screen.UiTranslateSettings.route) {
            val translateModel by settingsViewModel.translateModel.collectAsState()
            val whisperModel by settingsViewModel.whisperModel.collectAsState()
            val liveSource by settingsViewModel.liveTranslationSource.collectAsState()
            val hudShowOriginal by settingsViewModel.hudShowOriginal.collectAsState()
            val speakerChange by settingsViewModel.isSpeakerChangeDetectionEnabled.collectAsState()
            val modelCtx = androidx.compose.ui.platform.LocalContext.current
            val whisperStatus = androidx.compose.runtime.remember(whisperModel) {
                val spec = com.jstar.g1companion.download.ZipformerModelSpec.findByModelName(whisperModel)
                when {
                    spec == null -> null
                    com.jstar.g1companion.download.ZipformerModelSpec.isDownloaded(modelCtx, spec) ->
                        "Installed"
                    else -> "Not downloaded"
                }
            }
            val mlKitDownloaded by settingsViewModel.downloadedMlKitLanguages.collectAsState()
            com.jstar.g1companion.ui2.screens.G1FeatureSettingsScreen(
                title = "Translate Settings",
                sections = listOf(
                    "Model" to listOf(
                        com.jstar.g1companion.ui2.screens.G1SettingRow(
                            label = "Translate Model",
                            value = translateModel,
                            onClick = { navController.navigate(Screen.UiTranslateModel.route) }
                        ),
                        com.jstar.g1companion.ui2.screens.G1SettingRow(
                            label = "Transcribe Model",
                            value = settingsViewModel.whisperModelLabel(whisperModel),
                            onClick = { navController.navigate(Screen.UiTranscribeModel.route) }
                        ),
                        com.jstar.g1companion.ui2.screens.G1SettingRow(
                            label = "Speech Models",
                            value = whisperStatus ?: "Manage",
                            onClick = { navController.navigate(Screen.UiModels.route) }
                        ),
                        com.jstar.g1companion.ui2.screens.G1SettingRow(
                            label = "Offline language packs",
                            value = "${mlKitDownloaded.size} installed",
                            onClick = { navController.navigate(Screen.UiTranslationPacks.route) }
                        )
                    ),
                    "Audio" to listOf(
                        com.jstar.g1companion.ui2.screens.G1SettingRow(
                            label = "Voice Input",
                            value = com.jstar.g1companion.ui2.screens.G1MicSources
                                .firstOrNull { it.first == liveSource.name }?.second ?: "Phone",
                            onClick = { navController.navigate(Screen.UiTranslateMic.route) }
                        )
                    ),
                    "HeadUp" to listOf(
                        com.jstar.g1companion.ui2.screens.G1SettingRow(
                            label = "Show original text",
                            switchValue = hudShowOriginal,
                            onToggle = { settingsViewModel.setHudShowOriginal(it) }
                        ),
                        // Drives the ">>" marker in front of a translated line. It previously lived
                        // only under Settings > Advanced Audio, so it was invisible from the feature
                        // it belongs to; both switches read the same preference.
                        com.jstar.g1companion.ui2.screens.G1SettingRow(
                            label = "Different speakers (>>)",
                            switchValue = speakerChange,
                            onToggle = { settingsViewModel.setSpeakerChangeDetectionEnabled(it) }
                        )
                    )
                ),
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiTranslationPacks.route) {
            val downloaded by settingsViewModel.downloadedMlKitLanguages.collectAsState()
            val downloading by settingsViewModel.downloadingMlKitLanguages.collectAsState()
            val packError by settingsViewModel.mlKitPackError.collectAsState()
            androidx.compose.runtime.LaunchedEffect(Unit) {
                settingsViewModel.refreshMlKitLanguagePacks()
            }
            val rows = settingsViewModel.mlKitSupportedLanguages.entries
                .sortedBy { it.key }
                .map { (name, code) ->
                    val mlKitCode = com.jstar.g1companion.translator.MlKitLanguageMapper.toMlKitCode(code)
                    com.jstar.g1companion.ui2.screens.G1LanguagePackRow(
                        name = name,
                        appCode = code,
                        isDownloaded = mlKitCode != null && mlKitCode in downloaded,
                        isDownloading = mlKitCode != null && mlKitCode in downloading
                    )
                }
            com.jstar.g1companion.ui2.screens.G1TranslationPacksScreen(
                rows = rows,
                errorMessage = packError,
                onDownload = { settingsViewModel.downloadMlKitLanguagePack(it) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiTranslateModel.route) {
            val translateModel by settingsViewModel.translateModel.collectAsState()
            com.jstar.g1companion.ui2.screens.G1SingleSelectScreen(
                title = "Translate Model",
                options = settingsViewModel.translateModelOptions,
                selected = translateModel,
                onSelect = {
                    settingsViewModel.setTranslateModel(it)
                    navController.popBackStack()
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiTranscribeSettings.route) {
            val whisperModel by settingsViewModel.whisperModel.collectAsState()
            val sourceCode by settingsViewModel.sourceLanguage.collectAsState()
            val micSource by settingsViewModel.audioSource.collectAsState()
            com.jstar.g1companion.ui2.screens.G1FeatureSettingsScreen(
                title = "Transcribe Settings",
                sections = listOf(
                    "Model" to listOf(
                        com.jstar.g1companion.ui2.screens.G1SettingRow(
                            label = "Transcribe Model",
                            value = settingsViewModel.whisperModelLabel(whisperModel),
                            onClick = { navController.navigate(Screen.UiTranscribeModel.route) }
                        ),
                        com.jstar.g1companion.ui2.screens.G1SettingRow(
                            label = "Source Language",
                            value = settingsViewModel.supportedLanguages.entries
                                .firstOrNull { it.value == sourceCode }?.key ?: sourceCode,
                            onClick = { navController.navigate(Screen.UiTranscribeLanguage.route) }
                        ),
                        com.jstar.g1companion.ui2.screens.G1SettingRow(
                            label = "Speech Models",
                            value = "Manage",
                            onClick = { navController.navigate(Screen.UiModels.route) }
                        )
                    ),
                    "Audio" to listOf(
                        com.jstar.g1companion.ui2.screens.G1SettingRow(
                            label = "Microphone",
                            value = com.jstar.g1companion.ui2.screens.G1MicSources
                                .firstOrNull { it.first == micSource.name }?.second ?: "Phone",
                            onClick = { navController.navigate(Screen.UiTranscribeMic.route) }
                        )
                    )
                ),
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiTranslateMic.route) {
            val current by settingsViewModel.liveTranslationSource.collectAsState()
            com.jstar.g1companion.ui2.screens.G1SingleSelectScreen(
                title = "Voice Input",
                options = com.jstar.g1companion.ui2.screens.G1MicSources.map { it.second },
                selected = com.jstar.g1companion.ui2.screens.G1MicSources
                    .firstOrNull { it.first == current.name }?.second ?: "Phone",
                onSelect = { label ->
                    com.jstar.g1companion.ui2.screens.G1MicSources
                        .firstOrNull { it.second == label }
                        ?.let { choice ->
                            runCatching {
                                com.jstar.g1companion.service.MicLoopbackController.AudioSource
                                    .valueOf(choice.first)
                            }.getOrNull()?.let { settingsViewModel.setLiveTranslationSource(it) }
                        }
                    navController.popBackStack()
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiTranscribeMic.route) {
            val current by settingsViewModel.audioSource.collectAsState()
            com.jstar.g1companion.ui2.screens.G1SingleSelectScreen(
                title = "Microphone",
                options = com.jstar.g1companion.ui2.screens.G1MicSources.map { it.second },
                selected = com.jstar.g1companion.ui2.screens.G1MicSources
                    .firstOrNull { it.first == current.name }?.second ?: "Phone",
                onSelect = { label ->
                    com.jstar.g1companion.ui2.screens.G1MicSources
                        .firstOrNull { it.second == label }
                        ?.let { choice ->
                            runCatching {
                                com.jstar.g1companion.service.MicLoopbackController.AudioSource
                                    .valueOf(choice.first)
                            }.getOrNull()?.let { settingsViewModel.setAudioSource(it) }
                        }
                    navController.popBackStack()
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiTranscribeModel.route) {
            val whisperModel by settingsViewModel.whisperModel.collectAsState()
            val modelCtx = androidx.compose.ui.platform.LocalContext.current
            com.jstar.g1companion.ui2.screens.G1SingleSelectScreen(
                title = "Transcribe Model",
                options = settingsViewModel.whisperModelOptions,
                selected = settingsViewModel.whisperModelLabel(whisperModel),
                subtitleFor = { option ->
                    if (option == com.jstar.g1companion.viewmodel.SettingsViewModel.MODEL_LOCAL_OFFLINE) {
                        val installed = com.jstar.g1companion.download.ZipformerModelSpec.ALL
                            .count { com.jstar.g1companion.download.ZipformerModelSpec.isDownloaded(modelCtx, it) }
                        "Thai + English \u00B7 on-device \u00B7 $installed/2 installed"
                    } else {
                        null
                    }
                },
                onSelect = {
                    settingsViewModel.setWhisperModel(it)
                    navController.popBackStack()
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiTranscribeLanguage.route) {
            val whisperModel by settingsViewModel.whisperModel.collectAsState()
            val sourceCode by settingsViewModel.sourceLanguage.collectAsState()
            val options = settingsViewModel.sourceLanguagesForModel(whisperModel)
            val names = options.keys.sorted()
            com.jstar.g1companion.ui2.screens.G1SingleSelectScreen(
                title = "Source Language",
                options = names,
                selected = options.entries.firstOrNull { it.value == sourceCode }?.key
                    ?: names.firstOrNull() ?: "",
                onSelect = { name ->
                    options.entries.firstOrNull { it.key == name }
                        ?.let { settingsViewModel.setSourceLanguage(it.value) }
                    navController.popBackStack()
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiTranslate.route) {
            val micSource by settingsViewModel.liveTranslationSource.collectAsState()
            com.jstar.g1companion.ui2.screens.G1TranslateRoute(
                settings = settingsViewModel,
                translation = liveTranslationViewModel,
                onBack = { navController.popBackStack() },
                onOpenFeatureSettings = {
                    navController.navigate(Screen.UiTranslateSettings.route)
                },
                onOpenLanguagePacks = {
                    navController.navigate(Screen.UiTranslationPacks.route)
                },
                micLabel = com.jstar.g1companion.ui2.screens.micSourceLabel(micSource),
                onOpenMic = { navController.navigate(Screen.UiTranslateMic.route) }
            )
        }
        composable(Screen.UiMyG1.route) {
            val connected by connectionViewModel.isConnected.collectAsState()
            val glasses by repository.glassesState.collectAsState()
            val telemetry by repository.telemetry.collectAsState()
            val silentVm: DeviceSettingsViewModel = deviceSettingsViewModel
            val silentMode by silentVm.isSilentMode.collectAsState()
            androidx.compose.runtime.LaunchedEffect(connected) {
                if (connected) silentVm.fetchSilentMode()
            }
            com.jstar.g1companion.ui2.screens.G1MyGlassesScreen(
                isConnected = connected,
                batteryPercent = glasses?.batteryPercentage,
                onBack = { navController.popBackStack() },
                onOpenDeviceInfo = { navController.navigate(Screen.UiDeviceInfo.route) },
                onOpenHeadUp = { navController.navigate(Screen.UiHeadUp.route) },
                onOpenTouchBar = { navController.navigate(Screen.UiTouchBar.route) },
                isSilentMode = silentMode,
                onToggleSilentMode = { silentVm.setSilentMode(it) },
                caseBatteryPercent = telemetry.caseBatteryPercent,
                caseCharging = telemetry.caseCharging,
                inCase = telemetry.worn != true &&
                    (telemetry.lidOpen != null || telemetry.caseBatteryPercent != null),
                chargingLabel = when {
                    telemetry.caseCharging != null || telemetry.glassesCharging != null ->
                        telemetry.chargingLabel()
                    connected -> "Reading\u2026"
                    else -> "\u2014"
                },
                wearLabel = when {
                    telemetry.worn != null || telemetry.lidOpen != null -> telemetry.wearLabel()
                    connected -> "Reading\u2026"
                    else -> "\u2014"
                }
            )
        }

        composable(Screen.UiAdvancedAudio.route) {
            com.jstar.g1companion.ui2.screens.G1AdvancedAudioRoute(
                settings = settingsViewModel,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiCompanionSettings.route) {
            val micSource by settingsViewModel.defaultMicSource.collectAsState()
            val readPace by settingsViewModel.hudReadPace.collectAsState()
            val developer by settingsViewModel.developerMode.collectAsState()
            val autoAdaptive by settingsViewModel.isAutoAdaptiveAudioEnabled.collectAsState()
            val neuralAdaptive by settingsViewModel.isNeuralAdaptiveAudioEnabled.collectAsState()
            val rnNoise by settingsViewModel.isRNNoiseEnabled.collectAsState()
            val deepFilter by settingsViewModel.isDeepFilterEnabled.collectAsState()
            com.jstar.g1companion.ui2.screens.G1CompanionSettingsScreen(
                micSource = micSource.name,
                readPace = readPace,
                developerMode = developer,
                autoAdaptiveAudio = autoAdaptive,
                neuralAdaptiveAudio = neuralAdaptive,
                rnNoise = rnNoise,
                deepFilter = deepFilter,
                onSetMicSource = { name ->
                    runCatching {
                        com.jstar.g1companion.service.MicLoopbackController.AudioSource.valueOf(name)
                    }.getOrNull()?.let { settingsViewModel.setDefaultMicSource(it) }
                },
                onSetReadPace = { settingsViewModel.setHudReadPace(it) },
                onOpenModels = { navController.navigate(Screen.UiModels.route) },
                onOpenAudioLab = { navController.navigate(Screen.AudioBenchmark.route) },
                onOpenAdvancedAudio = { navController.navigate(Screen.UiAdvancedAudio.route) },
                onOpenApiKeys = { navController.navigate(Screen.UiApiKeys.route) },
                onOpenEventLog = { navController.navigate(Screen.UiEventLog.route) },
                onOpenMicTest = { navController.navigate(Screen.UiMicTest.route) },
                onOpenTouchBar = { navController.navigate(Screen.UiTouchBar.route) },
                onToggleAutoAdaptive = { settingsViewModel.setAutoAdaptiveAudioEnabled(it) },
                onToggleNeuralAdaptive = { settingsViewModel.setNeuralAdaptiveAudioEnabled(it) },
                onToggleRnNoise = { settingsViewModel.setRNNoiseEnabled(it) },
                onToggleDeepFilter = { settingsViewModel.setDeepFilterEnabled(it) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.UiGallery.route) {
            com.jstar.g1companion.ui2.demo.G1GalleryScreen(
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.AudioBenchmark.route) {
            AudioBenchmarkScreen(
                onBack = { navController.popBackStack() }
            )
        }

        }
    }
}

/**
 * Builds the sanitized diagnostics report and hands it to the system share sheet.
 *
 * The report is assembled by [com.jstar.g1companion.ui2.data.DiagnosticsReport], which only renders
 * an allowlist of fields and scrubs every event line, so no API key or transcript can leak into a
 * bug report. Failure to share is swallowed: the settings row must never crash the app.
 */
private fun exportDiagnostics(
    context: android.content.Context,
    repository: com.jstar.g1companion.repository.G1Repository,
    connectionViewModel: com.jstar.g1companion.viewmodel.ConnectionViewModel,
    eventMonitorViewModel: com.jstar.g1companion.viewmodel.EventMonitorViewModel,
    settingsViewModel: com.jstar.g1companion.viewmodel.SettingsViewModel
) {
    val telemetry = repository.telemetry.value
    val events = eventMonitorViewModel.events.value.map { logged ->
        // The timestamp plus the event's own text is all the BLE log has; the sanitizer drops
        // anything that looks like a credential or a transcript.
        "${logged.timestamp} ${logged.event}"
    }
    val report = com.jstar.g1companion.ui2.data.DiagnosticsReport.build(
        com.jstar.g1companion.ui2.data.DiagnosticsReport.Input(
            appVersion = com.jstar.g1companion.BuildConfig.VERSION_NAME,
            versionCode = com.jstar.g1companion.BuildConfig.VERSION_CODE.toLong(),
            buildType = com.jstar.g1companion.BuildConfig.BUILD_TYPE,
            androidRelease = android.os.Build.VERSION.RELEASE ?: "?",
            androidSdk = android.os.Build.VERSION.SDK_INT,
            deviceModel = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim(),
            g1Connected = connectionViewModel.isConnected.value,
            g1Name = connectionViewModel.currentG1?.name,
            g1Firmware = null,
            batteryPercent = telemetry.glassesBatteryPercent ?: telemetry.caseBatteryPercent,
            micSource = settingsViewModel.defaultMicSource.value.name,
            eventLines = events
        )
    )
    runCatching {
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_SUBJECT, "G1 Companion diagnostics")
            putExtra(android.content.Intent.EXTRA_TEXT, report)
        }
        context.startActivity(
            android.content.Intent.createChooser(intent, "Share diagnostics")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.onFailure {
        android.util.Log.w("G1App", "Could not share diagnostics: ${it.message}")
    }
}

/**
 * Increments every time the hosting lifecycle resumes.
 *
 * Screens use it as a `remember` key or a `LaunchedEffect` key so permission/preference state is
 * re-read after the user leaves for a system Settings page and comes back.
 */
@Composable
private fun rememberResumeTick(): Int {
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var tick by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.DisposableEffect(owner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick++
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return tick
}

/** Builds the allow-list rows from apps we have seen post notifications. */
private fun reloadNotifApps(
    context: android.content.Context
): List<com.jstar.g1companion.ui2.screens.G1AppRow> {
    val blocked = com.jstar.g1companion.notification.NotificationAppFilter.blockedPackages(context)
    return com.jstar.g1companion.notification.NotificationAppFilter.seenPackages(context).map { pkg ->
        val label = runCatching {
            val info = context.packageManager.getApplicationInfo(pkg, 0)
            context.packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(pkg)
        com.jstar.g1companion.ui2.screens.G1AppRow(
            packageName = pkg,
            label = label,
            allowed = !blocked.contains(pkg)
        )
    }
}

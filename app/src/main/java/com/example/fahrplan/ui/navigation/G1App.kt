package com.example.fahrplan.ui.navigation

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.fahrplan.ui.screens.DeviceSettingsScreen
import com.example.fahrplan.ui.screens.SettingsScreen
import com.example.fahrplan.ui.screens.HomeScreen
import com.example.fahrplan.ui.screens.LiveTranslationScreen
import com.example.fahrplan.ui.screens.LiveTranscriptionScreen
import com.example.fahrplan.ui.screens.MicLoopbackScreen
import com.example.fahrplan.ui.screens.EventMonitorScreen
import com.example.fahrplan.ui.screens.DownloaderScreen
import com.example.fahrplan.ui.screens.TextTranslationScreen
import com.example.fahrplan.ui.screens.WelcomeSplashScreen
import com.example.fahrplan.ui.screens.AIAssistantScreen
import com.example.fahrplan.ui.screens.NavigateScreen
import com.example.fahrplan.viewmodel.AIAssistantViewModel
import com.example.fahrplan.viewmodel.NavigateViewModel
import com.example.fahrplan.viewmodel.ConnectionViewModel
import com.example.fahrplan.viewmodel.DeviceSettingsViewModel
import com.example.fahrplan.viewmodel.HomeViewModel
import com.example.fahrplan.viewmodel.LiveTranslationViewModel
import com.example.fahrplan.viewmodel.LiveTranscriptionViewModel
import com.example.fahrplan.viewmodel.VoiceNotesViewModel
import com.example.fahrplan.viewmodel.SettingsViewModel
import com.example.fahrplan.viewmodel.EventMonitorViewModel
import com.example.fahrplan.viewmodel.DownloaderViewModel
import com.example.fahrplan.viewmodel.TextTranslationViewModel

sealed class Screen(val route: String) {
    object Splash : Screen("splash")
    object Home : Screen("home")
    object LiveTranslation : Screen("live_translation")
    object MicLoopback : Screen("voice_notes")
    object Settings : Screen("settings")
    object DeviceSettings : Screen("device_settings")
    object EventMonitor : Screen("event_monitor")
    object Downloader : Screen("downloader")
    object TextTranslation : Screen("text_translation")
    object LiveTranscription : Screen("live_transcription")
    object AIAssistant : Screen("ai_assistant")
    object Navigate : Screen("navigate")
}

@Composable
fun G1App(
    factory: ViewModelProvider.Factory,
    settingsViewModel: SettingsViewModel,
) {
    val navController = rememberNavController()
    // Instantiate connection, background AI listener, & background Google Maps mirror bound to NavHost lifecycle
    val connectionViewModel: ConnectionViewModel = viewModel(factory = factory)
    val aiAssistantViewModel: AIAssistantViewModel = viewModel(factory = factory)
    val navigateViewModel: NavigateViewModel = viewModel(factory = factory)

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions.values.all { it }) {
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

    NavHost(navController = navController, startDestination = Screen.Splash.route) {
        composable(Screen.Splash.route) {
            WelcomeSplashScreen(
                onSplashFinished = {
                    navController.navigate(Screen.Home.route) {
                        popUpTo(Screen.Splash.route) { inclusive = true }
                    }
                }
            )
        }
        composable(Screen.Home.route) {
            val homeViewModel: HomeViewModel = viewModel(factory = factory)
            val developerMode by settingsViewModel.developerMode.collectAsState()
            val isMapsMirrorEnabled by navigateViewModel.isMapsMirrorEnabled.collectAsState()
            HomeScreen(
                homeViewModel = homeViewModel,
                developerMode = developerMode,
                isMapsMirrorEnabled = isMapsMirrorEnabled,
                onNavigateToLiveTranslation = { navController.navigate(Screen.LiveTranslation.route) },
                onNavigateToMicLoopback = { navController.navigate(Screen.MicLoopback.route) },
                onNavigateToSettings = { navController.navigate(Screen.Settings.route) },
                onNavigateToDeviceSettings = { navController.navigate(Screen.DeviceSettings.route) },
                onNavigateToEventMonitor = { navController.navigate(Screen.EventMonitor.route) },
                onNavigateToDownloader = { navController.navigate(Screen.Downloader.route) },
                onNavigateToTextTranslation = { navController.navigate(Screen.TextTranslation.route) },
                onNavigateToLiveTranscription = { navController.navigate(Screen.LiveTranscription.route) },
                onNavigateToAIAssistant = { navController.navigate(Screen.AIAssistant.route) },
                onNavigateToMaps = { navController.navigate(Screen.Navigate.route) }
            )
        }
        composable(Screen.Navigate.route) {
            NavigateScreen(
                navigateViewModel = navigateViewModel,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.AIAssistant.route) {
            AIAssistantScreen(
                aiViewModel = aiAssistantViewModel,
                settingsViewModel = settingsViewModel,
                onBack = { navController.popBackStack() },
                onNavigateToSettings = { navController.navigate(Screen.Settings.route) }
            )
        }
        composable(Screen.DeviceSettings.route) {
            val deviceSettingsViewModel: DeviceSettingsViewModel = viewModel(factory = factory)
            DeviceSettingsScreen(
                viewModel = deviceSettingsViewModel,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.TextTranslation.route) {
            val textTranslationViewModel: TextTranslationViewModel = viewModel(factory = factory)
            TextTranslationScreen(
                viewModel = textTranslationViewModel,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.LiveTranslation.route) {
            val liveTranslationViewModel: LiveTranslationViewModel = viewModel(factory = factory)
            LiveTranslationScreen(
                liveTranslationViewModel = liveTranslationViewModel,
                settingsViewModel = settingsViewModel,
                connectionViewModel = connectionViewModel,
                onBack = { navController.popBackStack() },
                onNavigateToSettings = { navController.navigate(Screen.Settings.route) }
            )
        }
        composable(Screen.LiveTranscription.route) {
            val liveTranscriptionViewModel: LiveTranscriptionViewModel = viewModel(factory = factory)
            LiveTranscriptionScreen(
                liveTranscriptionViewModel = liveTranscriptionViewModel,
                settingsViewModel = settingsViewModel,
                connectionViewModel = connectionViewModel,
                onBack = { navController.popBackStack() },
                onNavigateToSettings = { navController.navigate(Screen.Settings.route) }
            )
        }
        composable(Screen.MicLoopback.route) {
            val voiceNotesViewModel: VoiceNotesViewModel = viewModel(factory = factory)
            MicLoopbackScreen(
                voiceNotesViewModel = voiceNotesViewModel,
                settingsViewModel = settingsViewModel,
                connectionViewModel = connectionViewModel,
                onBack = { navController.popBackStack() },
                onNavigateToSettings = { navController.navigate(Screen.Settings.route) }
            )
        }
        composable(Screen.Settings.route) {
            SettingsScreen(
                settingsViewModel = settingsViewModel,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.EventMonitor.route) {
            val eventMonitorViewModel: EventMonitorViewModel = viewModel(factory = factory)
            EventMonitorScreen(
                viewModel = eventMonitorViewModel,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.Downloader.route) {
            val downloaderViewModel: DownloaderViewModel = viewModel(factory = factory)
            DownloaderScreen(
                viewModel = downloaderViewModel,
                onBack = { navController.popBackStack() }
            )
        }

    }
}

package com.jstar.g1companion

import android.app.Application
import android.content.Intent
import android.os.Bundle
import com.jstar.g1companion.audio.AudioBenchmarkRunner
import com.jstar.g1companion.audio.BenchmarkLaunchRequest
import com.jstar.g1companion.audio.BenchmarkMode
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.jstar.g1companion.repository.G1Repository
import com.jstar.g1companion.ui.navigation.G1App
import com.jstar.g1companion.viewmodel.ConnectionViewModel
import com.jstar.g1companion.viewmodel.DeviceSettingsViewModel
import com.jstar.g1companion.viewmodel.LiveTranslationViewModel
import com.jstar.g1companion.viewmodel.LiveTranscriptionViewModel
import com.jstar.g1companion.viewmodel.VoiceNotesViewModel
import com.jstar.g1companion.viewmodel.SettingsViewModel
import com.jstar.g1companion.viewmodel.EventMonitorViewModel
import com.jstar.g1companion.viewmodel.DownloaderViewModel
import com.jstar.g1companion.viewmodel.TextTranslationViewModel
import com.jstar.g1companion.viewmodel.AIAssistantViewModel
import com.jstar.g1companion.viewmodel.NavigateViewModel
import com.jstar.g1companion.utils.SafeProxySelector

// --- Custom Factory to inject dependencies into ViewModels ---
class G1ViewModelFactory(
    private val application: Application,
    private val repository: G1Repository,
    private var settingsViewModel: SettingsViewModel? = null
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(SettingsViewModel::class.java) -> {
                SettingsViewModel(application, repository) as T
            }
            modelClass.isAssignableFrom(ConnectionViewModel::class.java) -> {
                ConnectionViewModel(application, repository) as T
            }
            modelClass.isAssignableFrom(DeviceSettingsViewModel::class.java) -> {
                DeviceSettingsViewModel(application, repository) as T
            }
            modelClass.isAssignableFrom(LiveTranslationViewModel::class.java) -> {
                LiveTranslationViewModel(application, repository, settingsViewModel!!) as T
            }
            modelClass.isAssignableFrom(LiveTranscriptionViewModel::class.java) -> {
                LiveTranscriptionViewModel(application, repository, settingsViewModel!!) as T
            }
            modelClass.isAssignableFrom(VoiceNotesViewModel::class.java) -> {
                VoiceNotesViewModel(application, repository, settingsViewModel!!) as T
            }
            modelClass.isAssignableFrom(EventMonitorViewModel::class.java) -> {
                EventMonitorViewModel(application, repository) as T
            }
            modelClass.isAssignableFrom(DownloaderViewModel::class.java) -> {
                DownloaderViewModel(application) as T
            }
            modelClass.isAssignableFrom(TextTranslationViewModel::class.java) -> {
                TextTranslationViewModel(application) as T
            }
            modelClass.isAssignableFrom(AIAssistantViewModel::class.java) -> {
                AIAssistantViewModel(application, repository, settingsViewModel!!) as T
            }
            modelClass.isAssignableFrom(NavigateViewModel::class.java) -> {
                NavigateViewModel(application, repository) as T
            }
            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }

    fun setSettingsViewModel(vm: SettingsViewModel) {
        this.settingsViewModel = vm
    }
}

class MainActivity : ComponentActivity() {

    // Application-scoped: a configuration change builds a new Activity, and a per-Activity\r
    // repository gave the glasses a second BLE connection/display manager alongside the surviving\r
    // ViewModels' instance. See G1Application.\r
    private val repository by lazy { (application as G1Application).repository }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        SafeProxySelector.install()
        AudioBenchmarkRunner.glassesProvider = { repository.connectedG1 }
        AudioBenchmarkRunner.repositoryProvider = { repository }

        val factory = G1ViewModelFactory(application, repository)
        val settingsViewModel = ViewModelProvider(this, factory)[SettingsViewModel::class.java]
        factory.setSettingsViewModel(settingsViewModel)
        AudioBenchmarkRunner.apiKeyProvider = { settingsViewModel.apiKey.value }
        handleBenchmarkIntent(intent)

        setContent {
            com.jstar.g1companion.ui2.theme.G1Theme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    G1App(
                        factory = factory,
                        settingsViewModel = settingsViewModel,
                        repository = repository
                    )
                }
            }
        }
        applySystemBarAppearance()
    }

    override fun onResume() {
        super.onResume()
        // The theme can change while the app is away (Theme screen or the phone's dark-mode toggle),
        // so the status/navigation bar icon colour is re-applied on every resume.
        applySystemBarAppearance()
    }

    /**
     * Dark status/navigation icons on a light palette, light icons on a dark one.
     *
     * The app never set this, so in Bright Mode the clock and battery stayed white on a near-white
     * background (BACKLOG B-15).
     */
    private fun applySystemBarAppearance() {
        val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        val resolvedDark = when (com.jstar.g1companion.ui2.theme.G1Appearance.mode) {
            "light" -> false
            "dark" -> true
            else -> (resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        controller.isAppearanceLightStatusBars = !resolvedDark
        controller.isAppearanceLightNavigationBars = !resolvedDark
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleBenchmarkIntent(intent)
    }

    private fun handleBenchmarkIntent(intent: Intent?) {
        val localTranslateJson = intent?.getStringExtra("benchmark_local_translate_json")
        if (!localTranslateJson.isNullOrBlank()) {
            intent.removeExtra("benchmark_local_translate_json")
            AudioBenchmarkRunner.runLocalTranslateBatch(
                context = applicationContext,
                inputFileName = localTranslateJson,
                inputCode = intent.getStringExtra("benchmark_local_translate_src") ?: "th",
                outputCode = intent.getStringExtra("benchmark_local_translate_dst") ?: "en"
            )
            return
        }
        val translateJson = intent?.getStringExtra("benchmark_translate_json")
        if (!translateJson.isNullOrBlank()) {
            intent.removeExtra("benchmark_translate_json")
            val model = intent.getStringExtra("benchmark_translate_model") ?: "gpt-4o-mini"
            AudioBenchmarkRunner.runTranslateBatch(applicationContext, translateJson, model)
            return
        }
        val wavName = intent?.getStringExtra("benchmark_wav") ?: return
        // Route the cold start straight to Audio Lab; the benchmark screen consumes the request
        // and auto-starts it. Without this the splash's onReady can replace the lab with Home.
        intent.putExtra("ui_route", "audio_benchmark")
        val mode = BenchmarkMode.fromCli(intent.getStringExtra("benchmark_mode"))
        val lang = intent.getStringExtra("benchmark_lang") ?: "th"
        val durationSec = intent.getIntExtra("benchmark_duration_sec", 122)
        val micSource = intent.getStringExtra("benchmark_source") ?: "phone"
        val autoStart = intent.getBooleanExtra("benchmark_autostart", true)
        AudioBenchmarkRunner.postLaunchRequest(
            BenchmarkLaunchRequest(
                wavName = wavName,
                mode = mode,
                language = lang,
                durationSec = durationSec,
                micSource = micSource,
                autoStart = autoStart
            )
        )
    }
}
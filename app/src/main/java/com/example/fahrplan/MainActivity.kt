package com.example.fahrplan

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.fahrplan.repository.G1Repository
import com.example.fahrplan.ui.navigation.G1App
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
import com.example.fahrplan.viewmodel.AIAssistantViewModel
import com.example.fahrplan.viewmodel.NavigateViewModel
import com.example.fahrplan.utils.SafeProxySelector

import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fahrplan.ui.theme.G1Theme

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
            modelClass.isAssignableFrom(HomeViewModel::class.java) -> {
                HomeViewModel(application, repository) as T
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

    // Shared instances scoped to the Activity lifecycle so they survive navigation
    private val repository by lazy { G1Repository(application) }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        SafeProxySelector.install()

        val factory = G1ViewModelFactory(application, repository)
        val settingsViewModel = ViewModelProvider(this, factory)[SettingsViewModel::class.java]
        factory.setSettingsViewModel(settingsViewModel)

        setContent {
            val themeMode by settingsViewModel.themeMode.collectAsStateWithLifecycle()
            G1Theme(themeMode = themeMode) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    G1App(
                        factory = factory,
                        settingsViewModel = settingsViewModel,
                        repository = repository
                    )
                }
            }
        }
    }
}
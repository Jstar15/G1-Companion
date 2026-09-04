package com.g1.companion.v2.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.g1.companion.v2.config.AppConfiguration
import com.g1.companion.v2.config.ConfigurationRepository
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = ConfigurationRepository.getInstance(application)
    val config: StateFlow<AppConfiguration> = repository.configFlow

    fun updateConfig(transform: (AppConfiguration) -> AppConfiguration) {
        viewModelScope.launch {
            repository.updateConfig(transform)
        }
    }
}

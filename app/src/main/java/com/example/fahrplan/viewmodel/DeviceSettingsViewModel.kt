package com.example.fahrplan.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fahrplan.repository.G1Repository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class DeviceSettingsViewModel(
    application: Application,
    private val repository: G1Repository
) : AndroidViewModel(application) {

    val isConnected = repository.isConnected
    val glassesState = repository.glassesState

    private val _brightnessLevel = MutableStateFlow(21) // range 0..42
    val brightnessLevel = _brightnessLevel.asStateFlow()

    private val _isAutoBrightness = MutableStateFlow(false)
    val isAutoBrightness = _isAutoBrightness.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage = _statusMessage.asStateFlow()

    private var setBrightnessJob: Job? = null

    init {
        fetchBrightness()
    }

    fun fetchBrightness() {
        viewModelScope.launch {
            if (!repository.isConnected.value) {
                _statusMessage.value = "Glasses not connected"
                return@launch
            }
            _isLoading.value = true
            val result = repository.getBrightness()
            if (result != null) {
                _brightnessLevel.value = result.first
                _isAutoBrightness.value = result.second
                _statusMessage.value = "Updated brightness from hardware"
            } else {
                _statusMessage.value = "Could not fetch brightness"
            }
            _isLoading.value = false
        }
    }

    fun setBrightnessLevel(level: Int) {
        val target = level.coerceIn(0, 42)
        _brightnessLevel.value = target
        setBrightnessJob?.cancel()
        setBrightnessJob = viewModelScope.launch {
            delay(150)
            repository.setBrightness(target, _isAutoBrightness.value)
        }
    }

    fun setAutoBrightness(enabled: Boolean) {
        _isAutoBrightness.value = enabled
        viewModelScope.launch {
            repository.setBrightness(_brightnessLevel.value, enabled)
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }
}

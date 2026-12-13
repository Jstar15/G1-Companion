package com.jstar.g1companion.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jstar.g1companion.repository.G1Repository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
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

    private val _isSilentMode = MutableStateFlow(false)
    val isSilentMode = _isSilentMode.asStateFlow()

    // Notification states
    private val _isNotificationAutoDisplay = MutableStateFlow(true)
    val isNotificationAutoDisplay = _isNotificationAutoDisplay.asStateFlow()

    private val _notificationTimeoutSeconds = MutableStateFlow(10)
    val notificationTimeoutSeconds = _notificationTimeoutSeconds.asStateFlow()

    private val _lastTestMsgId = MutableStateFlow<Int?>(null)
    val lastTestMsgId = _lastTestMsgId.asStateFlow()

    // Head Up Activation states
    private val _headUpAngle = MutableStateFlow(30) // range 0..60 deg
    val headUpAngle = _headUpAngle.asStateFlow()

    // Display Position & Depth states
    private val _displayHeight = MutableStateFlow(4) // range 0..8
    val displayHeight = _displayHeight.asStateFlow()

    private val _displayDepth = MutableStateFlow(5) // range 1..9
    val displayDepth = _displayDepth.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage = _statusMessage.asStateFlow()

    private var setBrightnessJob: Job? = null
    private var setHeadUpAngleJob: Job? = null

    init {
        // Keep the tile/toggle in sync with the hardware flag read on connect (and triple-tap).
        viewModelScope.launch {
            repository.silentMode.collect { state ->
                if (state != null) _isSilentMode.value = state
            }
        }
        fetchBrightness()
        fetchHeadUpAngle()
        fetchDisplaySettings()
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

    fun fetchHeadUpAngle() {
        viewModelScope.launch {
            if (!repository.isConnected.value) return@launch
            val angle = repository.getHeadUpAngle()
            if (angle != null) {
                _headUpAngle.value = angle
            }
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

    /** Reads the glasses' silent-mode flag (0x2B) so the UI shows real state. */
    fun fetchSilentMode() {
        viewModelScope.launch {
            val state = repository.getSilentMode()
            if (state != null) _isSilentMode.value = state
        }
    }

    fun setSilentMode(enabled: Boolean) {
        _isSilentMode.value = enabled
        viewModelScope.launch {
            repository.setSilentMode(enabled)
        }
    }

    fun setNotificationAutoDisplay(enabled: Boolean) {
        _isNotificationAutoDisplay.value = enabled
        viewModelScope.launch {
            repository.setNotificationAutoDisplay(enabled, _notificationTimeoutSeconds.value)
        }
    }

    fun setNotificationTimeoutSeconds(seconds: Int) {
        val target = seconds.coerceIn(1, 255)
        _notificationTimeoutSeconds.value = target
        viewModelScope.launch {
            repository.setNotificationAutoDisplay(_isNotificationAutoDisplay.value, target)
        }
    }

    fun sendTestNotification(
        title: String = "Test Notification",
        message: String = "This is a test notification from G1 Glasses App"
    ) {
        val msgId = (System.currentTimeMillis() and 0x7FFFFFFF).toInt()
        _lastTestMsgId.value = msgId
        viewModelScope.launch {
            _isLoading.value = true
            val success = repository.sendNotification(
                msgId = msgId,
                title = title,
                message = message
            )
            _statusMessage.value = if (success) "Test notification sent!" else "Failed to send notification"
            _isLoading.value = false
        }
    }

    fun clearTestNotification() {
        val msgId = _lastTestMsgId.value ?: return
        viewModelScope.launch {
            _isLoading.value = true
            val success = repository.clearNotification(msgId)
            if (success) {
                _lastTestMsgId.value = null
            }
            _statusMessage.value = if (success) "Notification cleared" else "Failed to clear notification"
            _isLoading.value = false
        }
    }

    fun setHeadUpAngle(angle: Int) {
        val target = angle.coerceIn(0, 60)
        _headUpAngle.value = target
        setHeadUpAngleJob?.cancel()
        setHeadUpAngleJob = viewModelScope.launch {
            delay(150)
            repository.setHeadUpAngle(target)
        }
    }

    fun calibrateHeadUp(set: Boolean) {
        viewModelScope.launch {
            _isLoading.value = true
            val success = repository.calibrateHeadUp(set)
            _statusMessage.value = if (success) {
                if (set) "Calibrated natural posture" else "Calibration reset"
            } else "Calibration failed"
            _isLoading.value = false
        }
    }

    fun fetchDisplaySettings() {
        viewModelScope.launch {
            if (!repository.isConnected.value) return@launch
            val res = repository.getDisplaySettings()
            if (res != null) {
                _displayHeight.value = res.first
                _displayDepth.value = res.second
            }
        }
    }

    fun setDisplayHeight(height: Int) {
        _displayHeight.value = height.coerceIn(0, 8)
    }

    fun setDisplayDepth(depth: Int) {
        _displayDepth.value = depth.coerceIn(1, 9)
    }

    fun startDisplayPreview() {
        viewModelScope.launch {
            _isLoading.value = true
            val ok = repository.setDisplaySettings(_displayHeight.value, _displayDepth.value, preview = true)
            _statusMessage.value = if (ok) "Live preview active" else "Preview failed"
            _isLoading.value = false
        }
    }

    fun applyDisplaySettings() {
        viewModelScope.launch {
            _isLoading.value = true
            val ok = repository.applyDisplaySettingsWithPreview(_displayHeight.value, _displayDepth.value)
            _statusMessage.value = if (ok) "Display settings saved" else "Failed to save display settings"
            _isLoading.value = false
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }
}

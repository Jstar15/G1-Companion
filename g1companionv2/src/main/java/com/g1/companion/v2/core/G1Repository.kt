package com.g1.companion.v2.core

import android.app.Application
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

class G1Repository(private val application: Application) {

    private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _isConnecting = MutableStateFlow(false)
    val isConnecting: StateFlow<Boolean> = _isConnecting.asStateFlow()

    private val _glassesState = MutableStateFlow<G1.State?>(null)
    val glassesState: StateFlow<G1.State?> = _glassesState.asStateFlow()

    var connectedG1: G1? = null
        private set

    val displayManager = G1DisplayManager(repositoryScope)

    fun connectToGlasses() {
        repositoryScope.launch {
            if (_isConnected.value || _isConnecting.value) return@launch
            _isConnecting.value = true
            try {
                G1.find(15.seconds).firstOrNull()?.let { found ->
                    if (found.connect(application, repositoryScope)) {
                        connectedG1 = found
                        displayManager.setG1(found)
                        _isConnected.value = true
                        repositoryScope.launch {
                            found.state.collect { state ->
                                _glassesState.value = state
                            }
                        }

                        repositoryScope.launch {
                            found.querySilentMode()
                            found.quickNoteEvents.collect { isPressed ->
                                if (isPressed) {
                                    found.setSilentMode(false)
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("G1Repository", "Failed to connect to G1 glasses", e)
            } finally {
                _isConnecting.value = false
            }
        }
    }

    fun setMicrophoneHeadLift(enabled: Boolean) {
        repositoryScope.launch {
            connectedG1?.setMicrophoneHeadLift(enabled)
        }
    }

    fun disconnect() {
        displayManager.setG1(null)
        repositoryScope.launch {
            connectedG1?.disconnect()
            connectedG1 = null
            _isConnected.value = false
            _glassesState.value = null
        }
    }

    fun getMicDataFlow(): Flow<ByteArray>? {
        return connectedG1?.micData
    }

    fun getDeviceEventsFlow(): Flow<G1Event>? {
        return connectedG1?.deviceEvents
    }

    companion object {
        @Volatile private var instance: G1Repository? = null

        fun getInstance(application: Application): G1Repository {
            return instance ?: synchronized(this) {
                instance ?: G1Repository(application).also { instance = it }
            }
        }
    }
}

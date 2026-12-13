package com.jstar.g1companion.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jstar.g1companion.core.G1Event
import com.jstar.g1companion.repository.G1Repository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LoggedEvent(
    val timestamp: String,
    val event: G1Event
)

@OptIn(ExperimentalCoroutinesApi::class)
class EventMonitorViewModel(
    application: Application,
    private val repository: G1Repository
) : AndroidViewModel(application) {

    private val _events = MutableStateFlow<List<LoggedEvent>>(emptyList())
    val events = _events.asStateFlow()

    private val timeFormatter = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())

    init {
        viewModelScope.launch {
            repository.isConnected.flatMapLatest { isConnected ->
                if (isConnected) {
                    repository.connectedG1?.deviceEvents ?: emptyFlow()
                } else {
                    emptyFlow()
                }
            }.collect { event ->
                val loggedEvent = LoggedEvent(
                    timestamp = timeFormatter.format(Date()),
                    event = event
                )
                _events.update { listOf(loggedEvent) + it.take(49) } // Keep last 50
            }
        }
    }

    fun clearLogs() {
        _events.value = emptyList()
    }
}

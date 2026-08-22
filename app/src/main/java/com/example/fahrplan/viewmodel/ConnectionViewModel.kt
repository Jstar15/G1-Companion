package com.example.fahrplan.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.example.fahrplan.repository.G1Repository

class ConnectionViewModel(
    application: Application,
    private val repository: G1Repository
) : AndroidViewModel(application) {

    val isConnected = repository.isConnected
    val isConnecting = repository.isConnecting

    fun connectToGlasses() = repository.connectToGlasses()

    override fun onCleared() {
        super.onCleared()
        repository.disconnect()
    }
}
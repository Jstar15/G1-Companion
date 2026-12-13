package com.jstar.g1companion.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.jstar.g1companion.repository.G1Repository

class ConnectionViewModel(
    application: Application,
    private val repository: G1Repository
) : AndroidViewModel(application) {

    val isConnected = repository.isConnected
    val isConnecting = repository.isConnecting
    val currentG1 get() = repository.connectedG1

    fun connectToGlasses() = repository.connectToGlasses()

    override fun onCleared() {
        super.onCleared()
        repository.disconnect()
    }
}
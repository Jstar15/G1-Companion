package com.example.fahrplan.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.example.fahrplan.repository.G1Repository
import kotlinx.coroutines.flow.map

class HomeViewModel(
    application: Application,
    private val repository: G1Repository
) : AndroidViewModel(application) {

    val connectionState = repository.glassesState.map { it?.connectionState }
    val batteryPercentage = repository.glassesState.map { it?.batteryPercentage }
    val isConnecting = repository.isConnecting

    fun connect() {
        repository.connectToGlasses()
    }
}
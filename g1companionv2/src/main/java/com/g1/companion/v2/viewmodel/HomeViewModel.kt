package com.g1.companion.v2.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.g1.companion.v2.core.G1
import com.g1.companion.v2.core.G1Repository
import kotlinx.coroutines.flow.StateFlow

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val g1Repository = G1Repository.getInstance(application)
    val isConnected: StateFlow<Boolean> = g1Repository.isConnected
    val isConnecting: StateFlow<Boolean> = g1Repository.isConnecting
    val glassesState: StateFlow<G1.State?> = g1Repository.glassesState

    fun toggleConnect() {
        if (isConnected.value || isConnecting.value) {
            g1Repository.disconnect()
        } else {
            g1Repository.connectToGlasses()
        }
    }
}

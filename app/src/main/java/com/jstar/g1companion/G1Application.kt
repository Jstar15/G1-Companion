package com.jstar.g1companion

import android.app.Application
import com.jstar.g1companion.core.G1Runtime
import com.jstar.g1companion.repository.G1Repository

/**
 * Application-scoped hardware state.
 *
 * `G1Repository` used to be created lazily per [MainActivity]. On a configuration change (rotation,
 * dark-mode toggle, font-size change) Android builds a new Activity, which built a second repository:
 * a second BLE connection, a second display manager and a second telemetry pipeline, while surviving
 * ViewModels still pointed at the old one. The glasses were then driven by two state machines.
 *
 * One repository now lives for the whole process, and every Activity/ViewModel resolves it from here.
 */
class G1Application : Application() {

    val repository: G1Repository by lazy { G1Repository(this) }

    override fun onCreate() {
        super.onCreate()
        // Published once so headless entry points (services, benchmark runner) always see the same
        // instance the UI is using.
        G1Runtime.repository = repository
    }
}

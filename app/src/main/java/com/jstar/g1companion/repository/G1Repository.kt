package com.jstar.g1companion.repository

import android.app.Application
import android.util.Log
import com.jstar.g1companion.core.G1
import com.jstar.g1companion.core.DeviceTelemetry
import com.jstar.g1companion.core.G1Event
import com.jstar.g1companion.core.G1DisplayManager
import com.jstar.g1companion.dashboard.HeadUpNewsController
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlin.time.Duration.Companion.seconds

class G1Repository(private val application: Application) {
    // Independent scope for hardware connections that survive ViewModel clears
    private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _isConnected = MutableStateFlow(false)
    val isConnected = _isConnected.asStateFlow()

    private val _isConnecting = MutableStateFlow(false)
    val isConnecting = _isConnecting.asStateFlow()

    private val _glassesState = MutableStateFlow<G1.State?>(null)
    val glassesState = _glassesState.asStateFlow()

    private val _telemetry = MutableStateFlow(DeviceTelemetry())
    /** Live case / charging / wear state folded from the device event stream. */
    val telemetry = _telemetry.asStateFlow()

    private val _silentMode = MutableStateFlow<Boolean?>(null)
    /** Last known glasses silent-mode flag; null until queried after a connection. */
    val silentMode = _silentMode.asStateFlow()

    @Volatile
    var connectedG1: G1? = null
        private set

    /**
     * The G1 instance that owns the GATT client, even after its state flow reported DISCONNECTED.
     *
     * [connectedG1] is cleared as soon as the device reports a lost connection, so a manual
     * `disconnect()` (or a second `connectToGlasses()`) had nothing left to tear down and the old
     * `G1` kept its GATT connection. This reference is cleared only when it is actually disconnected.
     */
    @Volatile
    private var activeG1: G1? = null

    val displayManager = G1DisplayManager(repositoryScope)
    val dashboardController = HeadUpNewsController(application, this, repositoryScope)

    /** Per-connection collectors; cancelled on disconnect so reconnects never stack duplicates. */
    private var stateJob: Job? = null
    private var deviceEventsJob: Job? = null

    /** Discovered stems for the scan sheet (display only; pairing still uses [connectToGlasses]). */
    fun discoverStems(duration: kotlin.time.Duration) =
        G1.discoverStems(duration)

    fun connectToGlasses() {
        repositoryScope.launch {
            if (_isConnected.value || _isConnecting.value) return@launch
            _isConnecting.value = true
            try {
                // A previous attempt (or a device-initiated drop) can leave a G1 object holding the
                // GATT client while connectedG1 is already null. Connect a fresh instance only after
                // that one is gone, otherwise its connection is orphaned.
                activeG1?.let { stale ->
                    if (stale !== connectedG1) {
                        runCatching { stale.disconnect() }
                        activeG1 = null
                    }
                }
                G1.find(15.seconds).firstOrNull()?.let { found ->
                    if (found.connect(application, repositoryScope)) {
                        attachConnectedDevice(found)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("G1Repository", "Connect failed: ${e.message}")
            } finally {
                // A failed/cancelled attempt used to leave _isConnecting stuck true, which wedged
                // every later connect() call behind the "already connecting" guard.
                _isConnecting.value = false
            }
        }
    }

    /** Wires a freshly connected device into the repository. */
    private fun attachConnectedDevice(found: G1) {
        activeG1 = found
        connectedG1 = found
        displayManager.setG1(found)
        _isConnected.value = true
        dashboardController.onConnectedChanged(true)

        stateJob?.cancel()
        stateJob = repositoryScope.launch {
            found.state.collect { state ->
                _glassesState.value = state
                when (state.connectionState) {
                    G1.ConnectionState.DISCONNECTED,
                    G1.ConnectionState.ERROR -> {
                        if (_isConnected.value) {
                            Log.i("G1Repository", "Glasses state lost -> Disconnected")
                        }
                        _isConnected.value = false
                        connectedG1 = null
                        displayManager.setG1(null)
                        dashboardController.onConnectedChanged(false)
                        _telemetry.value = DeviceTelemetry()
                        _silentMode.value = null
                    }
                    G1.ConnectionState.CONNECTED -> {
                        // P0-1: an auto-reconnect (Bluetooth off/on, walk out of range and back)
                        // brings the stems back to CONNECTED without going through connectToGlasses().
                        // Everything still pointed at null, so the UI said "Connected" while every
                        // send failed. Restore the binding here.
                        if (connectedG1 !== found) {
                            Log.i("G1Repository", "Auto-reconnect restored ${found.name}")
                            connectedG1 = found
                            displayManager.setG1(found)
                            dashboardController.onConnectedChanged(true)
                            repositoryScope.launch {
                                _silentMode.value = found.querySilentMode()
                            }
                        }
                        _isConnected.value = true
                    }
                    else -> Unit
                }
            }
        }

        // Read the real silent-mode flag on connect, and keep it in sync on triple tap.
        // Also route merged L+R OpenDashboard / CloseDashboard events to dashboardController so
        // head-up updates keep working even while the Activity is backgrounded or screen is locked.
        deviceEventsJob?.cancel()
        deviceEventsJob = repositoryScope.launch {
            _silentMode.value = found.querySilentMode()
            found.deviceEvents.collect { event ->
                _telemetry.value = _telemetry.value.reduce(event)
                when (event) {
                    is G1Event.OpenDashboard -> dashboardController.onHeadUp()
                    is G1Event.CloseDashboard -> dashboardController.onHeadDown()
                    is G1Event.TouchpadTripleTap -> {
                        Log.i("G1Repository", "Triple Tap detected, forcing Silent Mode OFF (3-byte FW 1.6.6)")
                        delay(120L)
                        found.setSilentMode(false)
                        _silentMode.value = false
                    }
                    else -> Unit
                }
            }
        }
    }

    fun disconnect() {
        stateJob?.cancel()
        stateJob = null
        deviceEventsJob?.cancel()
        deviceEventsJob = null
        dashboardController.onConnectedChanged(false)
        displayManager.setG1(null)
        // Fall back to activeG1: a device-initiated drop already cleared connectedG1, and returning
        // early there left the GATT client connected with nothing pointing at it.
        val g1 = connectedG1 ?: activeG1
        connectedG1 = null
        activeG1 = null
        repositoryScope.launch { g1?.disconnect() }
        _isConnected.value = false
        _isConnecting.value = false
        _glassesState.value = G1.State(G1.ConnectionState.DISCONNECTED, null)
        _silentMode.value = null
        // Telemetry is per-session; stale case/charging values would be misleading after unpairing.
        _telemetry.value = DeviceTelemetry()
    }

    suspend fun getBrightness(): Pair<Int, Boolean>? {
        val g1 = connectedG1 ?: return null
        val response = g1.getBrightness() ?: return null
        return Pair(response.brightness, response.isAutoBrightnessEnabled)
    }

    suspend fun setBrightness(level: Int, autoBrightness: Boolean): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.setBrightness(level, autoBrightness)
    }

    suspend fun wakeSync(): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.wakeSync()
    }

    suspend fun sendDashboardTimeWeather(bytes: ByteArray): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.sendDashboardTimeWeather(bytes)
    }

    suspend fun sendDashboardNudge(bytes: ByteArray): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.sendDashboardNudge(bytes)
    }

    suspend fun sendDashboardContent(bytes: ByteArray): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.sendDashboardContent(bytes)
    }

    suspend fun sendDashboardLayout(bytes: ByteArray): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.sendDashboardLayout(bytes)
    }

    suspend fun sendDashboardSettings(json: String): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.sendDashboardSettings(json)
    }

    suspend fun sendNotification(
        msgId: Int,
        title: String,
        message: String,
        appIdentifier: String = "com.jstar.g1companion",
        displayName: String = "G1 App"
    ): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.sendNotification(msgId, title, message, appIdentifier, displayName)
    }

    suspend fun clearNotification(msgId: Int): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.clearNotification(msgId)
    }

    suspend fun setNotificationAutoDisplay(enabled: Boolean, timeoutSeconds: Int): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.setNotificationAutoDisplay(enabled, timeoutSeconds)
    }

    suspend fun getSilentMode(): Boolean? {
        val g1 = connectedG1 ?: return null
        val state = g1.querySilentMode()
        if (state != null) _silentMode.value = state
        return state
    }

    suspend fun setSilentMode(enabled: Boolean): Boolean {
        val g1 = connectedG1 ?: return false
        val ok = g1.setSilentMode(enabled)
        if (ok) _silentMode.value = enabled
        return ok
    }

    suspend fun getHeadUpAngle(): Int? {
        val g1 = connectedG1 ?: return null
        val response = g1.getHeadUpAngle() ?: return null
        return response.angle
    }

    suspend fun teleprompterPage(seq: Int, page: Int, text: String): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.teleprompterPage(seq, page, text)
    }

    suspend fun teleprompterWindow(seq: Int, page: Int, lines: Int, text: String): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.teleprompterWindow(seq, page, lines, text)
    }

    suspend fun teleprompterTick(seq: Int): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.teleprompterTick(seq)
    }

    suspend fun exitTeleprompter(): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.exitTeleprompter()
    }

    suspend fun setHeadUpAngle(angle: Int): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.setHeadUpAngle(angle)
    }

    suspend fun calibrateHeadUp(set: Boolean): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.calibrateHeadUp(set)
    }

    suspend fun getDisplaySettings(): Pair<Int, Int>? {
        val g1 = connectedG1 ?: return null
        val response = g1.getDisplaySettings() ?: return null
        return Pair(response.height, response.depth)
    }

    suspend fun setDisplaySettings(height: Int, depth: Int, preview: Boolean): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.setDisplaySettings(height, depth, preview)
    }

    suspend fun applyDisplaySettingsWithPreview(height: Int, depth: Int): Boolean {
        val g1 = connectedG1 ?: return false
        return g1.applyDisplaySettingsWithPreview(height, depth)
    }
}
package com.example.fahrplan.core

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import no.nordicsemi.android.support.v18.scanner.BluetoothLeScannerCompat
import no.nordicsemi.android.support.v18.scanner.ScanCallback
import no.nordicsemi.android.support.v18.scanner.ScanResult
import no.nordicsemi.android.support.v18.scanner.ScanSettings
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

@OptIn(DelicateCoroutinesApi::class)
internal fun <T1, T2, R> StateFlow<T1>.combineState(
    flow2: StateFlow<T2>,
    scope: CoroutineScope = GlobalScope,
    sharingStarted: SharingStarted = SharingStarted.Eagerly,
    transform: (T1, T2) -> R
): StateFlow<R> = this.combine(flow2) {
        o1, o2 -> transform.invoke(o1, o2)
}.stateIn(scope, sharingStarted, transform.invoke(this.value, flow2.value))

class G1 {

    // internals -----------------------------------------------------------------------------------

    private val right: G1Device
    private val left: G1Device

    // externally visible --------------------------------------------------------------------------

    val id: String
    val name: String

    enum class ConnectionState { UNINITIALIZED, DISCONNECTED, CONNECTING, CONNECTED, DISCONNECTING, ERROR }
    data class State(
        val connectionState: ConnectionState,
        val batteryPercentage: Int?
    )
    val state: StateFlow<State>
    private var currentState: State? = null

    lateinit var micData: Flow<ByteArray>

    // NEW: Expose the button press state
    lateinit var quickNoteEvents: Flow<Boolean>

    lateinit var deviceEvents: Flow<G1Event>

    // construction --------------------------------------------------------------------------------

    private constructor(right: G1Device, left: G1Device) {
        val splitL = left.name.split("_")
        this.id = "${left.address}${right.address}".filter { it != ':' }
        this.name = "${splitL[0]}.${splitL[1]}"
        this.right = right
        this.left = left
        this.micData = merge(left.micData, right.micData)

        // NEW: Merge the button events from both stems
        this.quickNoteEvents = merge(left.quickNoteEvents, right.quickNoteEvents)

        this.deviceEvents = merge(left.deviceEvents, right.deviceEvents)

        this.state = right.state.combineState(left.state) { l, r ->
            val lConnectionState = l.connectionState
            val rConnectionState = r.connectionState
            val connectionState = when {
                lConnectionState == ConnectionState.CONNECTED && rConnectionState == ConnectionState.CONNECTED -> ConnectionState.CONNECTED
                lConnectionState == ConnectionState.DISCONNECTING || rConnectionState == ConnectionState.DISCONNECTING -> ConnectionState.DISCONNECTING
                lConnectionState == ConnectionState.DISCONNECTED && rConnectionState == ConnectionState.CONNECTED -> ConnectionState.DISCONNECTING
                lConnectionState == ConnectionState.CONNECTED && rConnectionState == ConnectionState.DISCONNECTED -> ConnectionState.DISCONNECTING
                lConnectionState == ConnectionState.CONNECTING || rConnectionState == ConnectionState.CONNECTING -> ConnectionState.CONNECTING
                lConnectionState == ConnectionState.DISCONNECTED && rConnectionState == ConnectionState.DISCONNECTED -> ConnectionState.DISCONNECTED
                lConnectionState == ConnectionState.ERROR || rConnectionState == ConnectionState.ERROR -> ConnectionState.ERROR
                else -> ConnectionState.UNINITIALIZED
            }

            val batteryPercentage = if(l.batteryPercentage == null || r.batteryPercentage == null) null else l.batteryPercentage.coerceAtMost(
                r.batteryPercentage
            )

            val current = currentState
            if(
                current != null &&
                connectionState == current.connectionState &&
                batteryPercentage == current.batteryPercentage
            ) {
                current
            } else {
                val newState = State(
                    connectionState = connectionState,
                    batteryPercentage = batteryPercentage
                )
                Log.d("G1", "G1_STATE - composing - ${l} and ${r} = ${newState}")
                currentState = newState
                newState
            }
        }
    }

    // connect / disconnect ------------------------------------------------------------------------

    suspend fun connect(context: Context, scope: CoroutineScope) = coroutineScope<Boolean> {
        if(state.value.connectionState == ConnectionState.CONNECTED) {
            true
        } else {
            val results = awaitAll(
                async { left.connect(context, scope) },
                async { right.connect(context, scope) }
            )
            if (results[0] == true && results[1] == true) {
                true
            } else {
                left.disconnect()
                right.disconnect()
                false
            }
        }
    }

    suspend fun disconnect() {
        left.disconnect()
        right.disconnect()
    }

    // requests ------------------------------------------------------------------------------------

    suspend fun displayTextPage(page: List<String>): Boolean = coroutineScope {
        val singleStringPage = page.joinToString("\n")
        Log.i("G1", "displayTextPage: sending '$singleStringPage'")
        val packet = SendTextPacket(
            singleStringPage,
            1,
            1
        )

        var success = false
        var attempts = 3
        while (!success && attempts > 0) {
            attempts--
            val results = awaitAll(
                async { left.sendRequestForResponse(packet) },
                async { right.sendRequestForResponse(packet) }
            )

            if (results[0] != null && results[1] != null) {
                success = true
            } else {
                if (results[0] == null) Log.e("G1", "displayTextPage: LEFT timeout, retrying pair...")
                if (results[1] == null) Log.e("G1", "displayTextPage: RIGHT timeout, retrying pair...")
                if (attempts > 0) delay(100.milliseconds)
            }
        }

        if (success) {
            Log.i("G1", "displayTextPage: success")
        }
        success
    }

    suspend fun stopDisplaying(): Boolean = coroutineScope {
        val packet = ExitRequestPacket()
        awaitAll(
            async { left.sendRequest(packet) },
            async { right.sendRequest(packet) }
        )
        true
    }

    suspend fun startMicrophone(): Boolean = coroutineScope {
        val packet = MicRequestPacket(true)
        awaitAll(
            async { right.sendRequest(packet) }
        )
        true
    }

    suspend fun stopMicrophone(): Boolean = coroutineScope {
        val packet = MicRequestPacket(false)
        awaitAll(
            async { right.sendRequest(packet) }
        )
        true
    }

    suspend fun setGlassesWear(enabled: Boolean): Boolean = coroutineScope {
        val packet = GlassesWearRequestPacket(enabled)
        awaitAll(
            async { right.sendRequest(packet) }
        )
        true
    }

    suspend fun setMicrophoneHeadLift(enabled: Boolean): Boolean = coroutineScope {
        val packet = MicHeadLiftRequestPacket(enabled)
        awaitAll(
            async { right.sendRequest(packet) }
        )
        true
    }

    suspend fun startEvenAIMode(): Boolean = coroutineScope {
        val packet = StartAIPacket("")
        awaitAll(
            async { left.sendRequestForResponse(packet) },
            async { right.sendRequestForResponse(packet) }
        )
        true
    }

    suspend fun stopEvenAIMode(): Boolean = coroutineScope {
        val packet = ExitRequestPacket()
        awaitAll(
            async { left.sendRequest(packet) },
            async { right.sendRequest(packet) }
        )
        true
    }

    suspend fun setSilentMode(enabled: Boolean): Boolean = coroutineScope {
        val packet = SilentModeRequestPacket(enabled)
        awaitAll(
            async { left.sendRequest(packet) },
            async { right.sendRequest(packet) }
        )
        true
    }

    suspend fun querySilentMode(): Boolean = coroutineScope {
        val packet = SilentModeQueryPacket()
        awaitAll(
            async { left.sendRequest(packet) },
            async { right.sendRequest(packet) }
        )
        true
    }

    // find devices --------------------------------------------------------------------------------

    companion object {
        fun find(duration: Duration) = callbackFlow<G1?> {
            data class FoundPair(
                val left: ScanResult? = null,
                val right: ScanResult? = null
            )

            val scanner = BluetoothLeScannerCompat.getScanner()
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .setReportDelay(0)
                .setUseHardwareFilteringIfSupported(true)
                .build()
            val foundAddresses = mutableListOf<String>()
            val foundPairs = mutableMapOf<String, FoundPair>()
            val callback = object: ScanCallback() {

                @SuppressLint("MissingPermission")
                private fun processResults(results: List<ScanResult?>) {
                    results
                        .filter { it ->
                            it != null
                                    && it.device.name != null
                                    && it.device.name.startsWith(DEVICE_NAME_PREFIX)
                                    && foundAddresses.contains(it.device.address).not()
                        }
                        .forEach { result ->
                            val found = result!!
                            foundAddresses.add(found.device.address)
                            val parts = found.device.name.split("_")
                            if (parts.size >= 3) {
                                val pairId = parts[1]
                                val side = parts[2]
                                val existingPair = foundPairs[pairId] ?: FoundPair()
                                val updatedPair = if (side == "L") {
                                    existingPair.copy(left = found)
                                } else {
                                    existingPair.copy(right = found)
                                }

                                if (updatedPair.left != null && updatedPair.right != null) {
                                    foundPairs.remove(pairId)
                                    trySendBlocking(
                                        G1(
                                            G1Device(updatedPair.right),
                                            G1Device(updatedPair.left)
                                        )
                                    )
                                } else {
                                    foundPairs[pairId] = updatedPair
                                }
                            }
                        }
                }

                @SuppressLint("MissingPermission")
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    processResults(listOf(result))
                }

                @SuppressLint("MissingPermission")
                override fun onBatchScanResults(results: List<ScanResult?>) {
                    processResults(results)
                }
            }
            scanner.startScan(listOf(), settings, callback)
            Handler(Looper.getMainLooper()).postDelayed({
                scanner.stopScan(callback)
                trySendBlocking(null)
            }, duration.inWholeMilliseconds)
            awaitClose {
                scanner.stopScan(callback)
            }
        }
    }
}
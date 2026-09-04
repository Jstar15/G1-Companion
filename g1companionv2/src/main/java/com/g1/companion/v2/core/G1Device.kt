package com.g1.companion.v2.core

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import no.nordicsemi.android.ble.ktx.suspend
import no.nordicsemi.android.support.v18.scanner.ScanResult
import java.util.Date
import kotlin.time.Duration.Companion.seconds

class G1Device(
    private val scanResult: ScanResult
) {
    @SuppressLint("MissingPermission")
    val name: String = scanResult.device.name ?: "Even G1"
    val address: String = scanResult.device.address

    data class State(
        val connectionState: G1.ConnectionState = G1.ConnectionState.UNINITIALIZED,
        val batteryPercentage: Int? = null
    )

    private val writableState = MutableStateFlow(State())
    val state = writableState.asStateFlow()

    private val writableMicData = MutableSharedFlow<ByteArray>()
    val micData = writableMicData.asSharedFlow()

    private val writableQuickNoteEvents = MutableSharedFlow<Boolean>()
    val quickNoteEvents = writableQuickNoteEvents.asSharedFlow()

    private val writableDeviceEvents = MutableSharedFlow<G1Event>()
    val deviceEvents = writableDeviceEvents.asSharedFlow()

    private lateinit var manager: G1BLEManager

    @SuppressLint("MissingPermission")
    suspend fun connect(context: Context, scope: CoroutineScope): Boolean {
        if (!this::manager.isInitialized) {
            manager = G1BLEManager(context, scope)
            scope.launch {
                manager.connectionState.collect {
                    writableState.value = state.value.copy(connectionState = it)
                }
            }
            scope.launch {
                manager.incoming.collect { packet ->
                    when (packet) {
                        is BatteryLevelResponsePacket -> {
                            if (state.value.batteryPercentage != packet.level) {
                                writableState.value = state.value.copy(batteryPercentage = packet.level)
                            }
                        }
                        is MicDataPacket -> {
                            scope.launch { writableMicData.emit(packet.data) }
                        }
                        is QuickNotePacket -> {
                            scope.launch { writableQuickNoteEvents.emit(packet.isPressed) }
                        }
                        is DeviceEventPacket -> {
                            packet.toEvent()?.let { event ->
                                scope.launch { writableDeviceEvents.emit(event) }
                            }
                        }
                        is SilentModeResponsePacket -> {
                            if (packet.isEnabled) {
                                scope.launch { manager.send(SilentModeRequestPacket(false)) }
                            }
                        }
                        else -> {
                            val request = currentRequest
                            if (request != null && (packet.responseTo == request.outgoing.type || packet is GenericSuccessResponsePacket)) {
                                request.callback(packet)
                                advanceQueue()
                            }
                        }
                    }
                }
            }
        }
        return try {
            manager.connect(scanResult.device)
                .useAutoConnect(true)
                .retry(3)
                .timeout(30_000)
                .suspend()

            manager.highSpeedMode()
            startPeriodicBatteryCheck(scope)
            true
        } catch (e: Throwable) {
            Log.e("G1Device", "Error connecting: $e")
            false
        }
    }

    suspend fun disconnect() {
        stopHeartbeat()
        runCatching { manager.disconnect().suspend() }
    }

    private val REQUEST_EXPIRATION_MILLIS = 5000

    private data class Request(
        val outgoing: OutgoingPacket,
        val callback: (IncomingPacket?) -> Unit,
        val expires: Long = 0
    )

    private val queuedRequests = mutableListOf<Request>()
    private var currentRequest: Request? = null

    suspend fun sendRequest(outgoing: OutgoingPacket) = manager.send(outgoing)

    suspend fun sendRequestForResponse(outgoing: OutgoingPacket): IncomingPacket? {
        val deferred = CompletableDeferred<IncomingPacket?>()
        val request = Request(outgoing = outgoing, callback = { deferred.complete(it) })

        if (queuedRequests.isEmpty() && currentRequest == null) {
            currentRequest = request.copy(expires = Date().time + REQUEST_EXPIRATION_MILLIS)
            if (!manager.send(outgoing)) {
                currentRequest = null
                return null
            }
        } else {
            queuedRequests.add(request)
        }

        return deferred.await()
    }

    private var batteryCheckJob: Job? = null

    private fun startPeriodicBatteryCheck(scope: CoroutineScope) {
        batteryCheckJob?.cancel()
        batteryCheckJob = scope.launch {
            while (isActive) {
                sendBatteryCheck()
                delay(15.seconds)
            }
        }
    }

    private suspend fun sendBatteryCheck() {
        manager.send(BatteryLevelRequestPacket())
        manager.send(SilentModeQueryPacket())

        val request = currentRequest
        if (request != null && request.expires < Date().time) {
            request.callback(null)
            advanceQueue()
        }
    }

    private suspend fun advanceQueue() {
        var nextRequest = queuedRequests.removeFirstOrNull()
        var successfullySent = false
        while (nextRequest != null && !successfullySent) {
            currentRequest = nextRequest.copy(expires = Date().time + REQUEST_EXPIRATION_MILLIS)
            successfullySent = manager.send(nextRequest.outgoing)
            if (!successfullySent) {
                nextRequest.callback(null)
                nextRequest = queuedRequests.removeFirstOrNull()
            }
        }
        if (nextRequest == null) {
            currentRequest = null
        }
    }

    private fun stopHeartbeat() {
        batteryCheckJob?.cancel()
        batteryCheckJob = null
    }
}

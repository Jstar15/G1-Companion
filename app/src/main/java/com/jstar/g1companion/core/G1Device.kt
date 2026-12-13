package com.jstar.g1companion.core

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import no.nordicsemi.android.ble.ktx.suspend
import no.nordicsemi.android.support.v18.scanner.ScanResult
import java.util.Date
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

internal class G1Device(
    private val scanResult: ScanResult
) {

    companion object {
        /** ~0.6 s of LC3 frames per stem; enough to absorb a decode/DSP hiccup, not to lag audio. */
        private const val MIC_PACKET_BUFFER = 32

        /** Diagnostic: raw LC3 mic frames received from the glasses (all stems). */
        val micPacketsSeen = AtomicInteger(0)
    }

    @SuppressLint("MissingPermission")
    val name = scanResult.device.name
    val address = scanResult.device.address

    // state flow ----------------------------------------------------------------------------------

    data class State(
        val connectionState: G1.ConnectionState = G1.ConnectionState.UNINITIALIZED,
        val batteryPercentage: Int? = null
    )

    private val writableState = MutableStateFlow<State>(State())
    val state = writableState.asStateFlow()

    private val writableMicData = MutableSharedFlow<ByteArray>(
        // Bounded, lossy mailbox. With the default rendezvous buffer every microphone packet
        // spawned a coroutine that suspended until the collector drained it, so a consumer that
        // fell behind (LC3 decode + DSP + ASR buffering) piled up hundreds of suspended coroutines
        // and megabytes of audio until the BLE stack stalled and the session died.
        extraBufferCapacity = MIC_PACKET_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val micData = writableMicData.asSharedFlow()

    // NEW: Expose the hardware button events
    private val writableQuickNoteEvents = MutableSharedFlow<Boolean>()
    val quickNoteEvents = writableQuickNoteEvents.asSharedFlow()

    private val writableDeviceEvents = MutableSharedFlow<G1Event>(extraBufferCapacity = 16)
    val deviceEvents = writableDeviceEvents.asSharedFlow()

    // manager -------------------------------------------------------------------------------------

    private lateinit var manager: G1BLEManager

    /** Collectors started by [connect]; cancelled in [disconnect] so reconnects never stack them. */
    private var connectionStateJob: Job? = null
    private var incomingJob: Job? = null

    // connection ----------------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    suspend fun connect(context: Context, scope: CoroutineScope): Boolean {
        if(this::manager.isInitialized.not()) {
            manager = G1BLEManager(context)
            connectionStateJob?.cancel()
            connectionStateJob = scope.launch {
                manager.connectionState.collect {
                    Log.d("G1Device", "CONNECTION_STATUS ${scanResult.device.name} = ${it}")
                    writableState.value = state.value.copy(
                        connectionState = it
                    )
                }
            }
            incomingJob?.cancel()
            incomingJob = scope.launch {
                manager.incoming.collect { packet ->
                    when(packet) {
                        is BatteryLevelResponsePacket -> {
                            if(state.value.batteryPercentage != packet.level) {
                                writableState.value = state.value.copy(
                                    batteryPercentage = packet.level
                                )
                            }
                        }
                        is MicDataPacket -> {
                            // Suppressed logging to avoid console spam during high-speed audio stream.
                            // Never suspend here: tryEmit (DROP_OLDEST) discards the stalest frame
                            // when the consumer is behind instead of blocking the BLE notification.
                            micPacketsSeen.incrementAndGet()
                            writableMicData.tryEmit(packet.data)
                        }
                        // NEW: Listen for the TouchBar packet and emit its state
                        is QuickNotePacket -> {
                            Log.d("G1Device", "TouchBar Packet received. Pressed: ${packet.isPressed}")
                            scope.launch {
                                writableQuickNoteEvents.emit(packet.isPressed)
                            }
                        }
                        is DeviceEventPacket -> {
                            val event = packet.toEvent()
                            Log.d(
                                "G1Device",
                                "Device Event Packet [${scanResult.device.name}]: sub=0x%02x payload=0x%02x -> %s"
                                    .format(packet.sub, packet.payload, event)
                            )
                            event?.let { parsed ->
                                if (!writableDeviceEvents.tryEmit(parsed)) {
                                    scope.launch { writableDeviceEvents.emit(parsed) }
                                }
                            }
                        }
                        is SilentModeResponsePacket -> {
                            // Answer the pending 0x2B query instead of driving the state. The old
                            // branch noticed Silent Mode ON and immediately sent SilentModeRequest(false),
                            // so every 15 s battery poll silently reverted the user's own setting.
                            // The head must be cleared when its answer arrives: advanceQueue() only
                            // sends while nothing is in flight, so leaving it set wedged the queue.
                            val matched = requestMutex.withLock {
                                val request = currentRequest
                                if (request != null &&
                                    (request.outgoing.type == packet.responseTo ||
                                        packet is GenericSuccessResponsePacket)
                                ) {
                                    currentRequest = null
                                    request
                                } else {
                                    null
                                }
                            }
                            if (matched != null) {
                                runCatching { matched.callback.invoke(packet) }
                                advanceQueue()
                            }
                        }
                        else -> {
                            // is this the response we're expecting?
                            val matched = requestMutex.withLock {
                                val request = currentRequest
                                if (request != null &&
                                    (packet.responseTo == request.outgoing.type ||
                                        packet is GenericSuccessResponsePacket)
                                ) {
                                    currentRequest = null
                                    request
                                } else {
                                    null
                                }
                            }
                            if (matched != null) {
                                // service the request, and advance the queue until a command is successfully sent
                                runCatching { matched.callback.invoke(packet) }
                                advanceQueue()
                            } else {
                                // TODO: emit it as an unrequested packet
                            }
                        }
                    }
                }
            }
        }
        try {
            manager.connect(scanResult.device)
                .useAutoConnect(true)
                .retry(3)
                .timeout(30_000)
                .suspend()

            // High speed mode
            manager.highSpeedMode()

            startPeriodicBatteryCheck(scope)
            return true
        } catch (e: Throwable) {
            Log.e(
                "G1BLEManager",
                "ERROR: Device connection error ${e}"
            )
            return false
        }
    }

    suspend fun disconnect() {
        stopHeartbeat()
        // The collectors belong to this connection; leaving them running made every reconnect add
        // another copy of the same subscriber (duplicate packets, growing state writes).
        connectionStateJob?.cancel()
        connectionStateJob = null
        incomingJob?.cancel()
        incomingJob = null
        requestMutex.withLock {
            queuedRequests.clear()
            currentRequest = null
        }
        // Nordic BLE throws InvalidRequestException when the manager is already disconnected;
        // cleanup paths must never crash the UI/main thread because of that race.
        runCatching { manager.disconnect().suspend() }
            .onFailure { Log.w("G1BLEManager", "disconnect skipped/failed: ${it.message}") }
        // Release the GATT and the manager's own job. The next connect() builds a fresh G1Device.
        runCatching { manager.close() }
            .onFailure { Log.w("G1BLEManager", "manager close failed: ${it.message}") }
    }

    /**
     * Sends the next queued request. Serialised so two callers cannot both claim the queue head.
     *
     * An **expired** head is not in flight any more: it is cleared here (and its caller completed
     * outside the lock) so a request whose answer never arrived cannot wedge the wire. Without this
     * the in-flight guard below turned one unanswered packet into a permanent deadlock - every later
     * WAKE_SYNC / SESSION_INIT / MIC_CONTROL timed out, which broke transcription, translation and
     * every HUD update at once.
     */
    private suspend fun advanceQueue() {
        val completions = mutableListOf<Request>()
        requestMutex.withLock {
            val current = currentRequest
            if (current != null) {
                if (current.expires >= Date().time) return@withLock
                currentRequest = null
                completions += current
            }
            var nextRequest = queuedRequests.removeFirstOrNull()
            var successfullySent = false
            while (nextRequest != null && !successfullySent) {
                currentRequest = nextRequest.copy(
                    expires = Date().time + REQUEST_EXPIRATION_MILLIS
                )
                successfullySent = manager.send(nextRequest.outgoing)
                if (!successfullySent) {
                    completions += nextRequest
                    nextRequest = queuedRequests.removeFirstOrNull()
                }
            }
            if (nextRequest == null) {
                currentRequest = null
            }
        }
        // Completed outside the monitor: the awaiting coroutine resumes immediately and may call
        // sendRequestForResponse() again, which needs requestMutex.
        completions.forEach { runCatching { it.callback(null) } }
    }

    // request and response mechanism --------------------------------------------------------------

    private val REQUEST_EXPIRATION_MILLIS = 5000

    private data class Request(
        val outgoing: OutgoingPacket,
        val callback: (IncomingPacket?) -> Unit,
        val expires: Long = 0
    )

    /** Guards [queuedRequests] and [currentRequest]; the BLE collector and callers both touch them. */
    private val requestMutex = Mutex()
    private val queuedRequests = mutableListOf<Request>()
    private var currentRequest: Request? = null

    suspend fun sendRequest(outgoing: OutgoingPacket) = manager.send(outgoing)

    suspend fun sendRequestForResponse(outgoing: OutgoingPacket, timeoutMs: Long = 1000L): IncomingPacket? {
        val deferred = CompletableDeferred<IncomingPacket?>()
        val request = Request(
            outgoing = outgoing,
            callback = { if (!deferred.isCompleted) deferred.complete(it) }
        )

        var staleHead: Request? = null
        val sentImmediately = requestMutex.withLock {
            // Drop a head whose answer never came before deciding where this request goes.
            val head = currentRequest
            if (head != null && head.expires < Date().time) {
                currentRequest = null
                staleHead = head
            }
            if (queuedRequests.isEmpty() && currentRequest == null) {
                currentRequest = request.copy(expires = Date().time + timeoutMs)
                true
            } else {
                queuedRequests.add(request)
                false
            }
        }
        staleHead?.let { runCatching { it.callback(null) } }

        if (sentImmediately && !manager.send(outgoing)) {
            val clearedCurrent = requestMutex.withLock {
                if (currentRequest?.callback === request.callback) {
                    currentRequest = null
                    true
                } else {
                    false
                }
            }
            // Drain only when this call owned the queue head: another caller may have queued a
            // request while the send was failing, and returning without releasing the queue left
            // those to expire.
            if (clearedCurrent) advanceQueue()
            return null
        }

        val result = kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { deferred.await() }
        if (result == null) {
            val wasCurrent = requestMutex.withLock {
                val isCurrent = currentRequest?.callback === request.callback
                if (isCurrent) {
                    currentRequest = null
                } else {
                    queuedRequests.removeAll { it.callback === request.callback }
                }
                isCurrent
            }
            if (wasCurrent) advanceQueue()
        }
        return result
    }

    // heartbeat (battery check) -------------------------------------------------------------------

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
        if(!manager.send(BatteryLevelRequestPacket())) {
            // TODO: log error
        }
        
        // Also check silent mode to ensure it's OFF
        manager.send(SilentModeQueryPacket())

        // Clear an expired head and drain the queue. This used to call request.callback(null) itself
        // without clearing currentRequest, so the in-flight guard in advanceQueue() saw a live head
        // forever and no request/response packet was ever sent again.
        advanceQueue()
    }

    private fun stopHeartbeat() {
        batteryCheckJob?.cancel()
        batteryCheckJob = null
    }
}
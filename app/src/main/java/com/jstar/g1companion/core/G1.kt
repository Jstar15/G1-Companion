package com.jstar.g1companion.core

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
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
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import kotlin.time.Duration

@OptIn(DelicateCoroutinesApi::class)
internal fun <T1, T2, R> StateFlow<T1>.combineState(
    flow2: StateFlow<T2>,
    scope: CoroutineScope,
    sharingStarted: SharingStarted = SharingStarted.Eagerly,
    transform: (T1, T2) -> R
): StateFlow<R> = this.combine(flow2) {
        o1, o2 -> transform.invoke(o1, o2)
}.stateIn(scope, sharingStarted, transform.invoke(this.value, flow2.value))

class G1 {

    // internals -----------------------------------------------------------------------------------

    private val right: G1Device
    private val left: G1Device

    /**
     * Owns this instance's state flows. The old code defaulted `combineState` to GlobalScope, so
     * every G1 ever created kept collecting for the life of the process.
     */
    private val instanceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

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
    lateinit var leftDeviceEvents: Flow<G1Event>
    lateinit var rightDeviceEvents: Flow<G1Event>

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

        this.leftDeviceEvents = left.deviceEvents
        this.rightDeviceEvents = right.deviceEvents
        this.deviceEvents = merge(left.deviceEvents, right.deviceEvents)

        this.state = right.state.combineState(left.state, instanceScope) { l, r ->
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
        instanceScope.cancel()
        left.disconnect()
        right.disconnect()
    }

    // requests ------------------------------------------------------------------------------------

    suspend fun displayTextPage(page: List<String>): Boolean {
        val singleStringPage = page.joinToString("\n")
        Log.i("G1", "displayTextPage: sending '$singleStringPage'")
        val packet = SendTextPacket(
            singleStringPage,
            1,
            1
        )
        return sendBothSequential(packet)
    }

    suspend fun stopDisplaying(): Boolean = coroutineScope {
        val packet = ExitRequestPacket()
        sendBothParallel(packet)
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
        sendBothParallel(packet)
        true
    }

    suspend fun setSilentMode(enabled: Boolean): Boolean = coroutineScope {
        val packet = SilentModeRequestPacket(enabled)
        sendBothParallel(packet)
        true
    }

    /**
     * Reads the glasses' silent-mode flag (0x2B). Returns null when the stems did not answer, so the
     * UI can keep its previous state instead of falsely reporting "On".
     */
    suspend fun querySilentMode(): Boolean? = coroutineScope {
        val packet = SilentModeQueryPacket()
        val responses = awaitAll(
            async { left.sendRequestForResponse(packet, 700L) },
            async { right.sendRequestForResponse(packet, 700L) }
        )
        responses.asSequence()
            .filterIsInstance<SilentModeResponsePacket>()
            .map { it.isEnabled }
            .firstOrNull()
    }

    // brightness protocol (0x29 / 0x01) -----------------------------------------------------------

    suspend fun getBrightness(): BrightnessResponsePacket? = coroutineScope {
        val packet = GetBrightnessRequestPacket()
        val response = right.sendRequestForResponse(packet)
        response as? BrightnessResponsePacket
    }

    suspend fun setBrightness(brightness: Int, autoBrightness: Boolean): Boolean = coroutineScope {
        val packet = SetBrightnessRequestPacket(brightness, autoBrightness)
        right.sendRequest(packet)
    }

    // head up activation & calibration protocol (0x32 / 0x0B / 0x10) ------------------------------

    suspend fun getHeadUpAngle(): HeadUpAngleResponsePacket? = coroutineScope {
        val packet = GetHeadUpAngleRequestPacket()
        val response = right.sendRequestForResponse(packet)
        response as? HeadUpAngleResponsePacket
    }

    suspend fun setHeadUpAngle(angle: Int): Boolean = coroutineScope {
        val packet = SetHeadUpAngleRequestPacket(angle)
        right.sendRequest(packet)
    }

    suspend fun calibrateHeadUp(set: Boolean): Boolean = coroutineScope {
        val subcommand = if (set) 2 else 1
        val packet = CalibrateHeadUpRequestPacket(subcommand)
        right.sendRequest(packet)
    }

    // display height & depth protocol (0x3B / 0x26) -----------------------------------------------

    private var displaySettingsSeq = 0

    suspend fun getDisplaySettings(): DisplaySettingsResponsePacket? = coroutineScope {
        val packet = GetDisplaySettingsRequestPacket()
        val response = right.sendRequestForResponse(packet)
        response as? DisplaySettingsResponsePacket
    }

    suspend fun setDisplaySettings(height: Int, depth: Int, preview: Boolean = false): Boolean = coroutineScope {
        val seq = (displaySettingsSeq++) % 256
        val packet = SetDisplaySettingsPacket(seq, preview, height, depth)
        right.sendRequest(packet)
    }

    suspend fun applyDisplaySettingsWithPreview(height: Int, depth: Int): Boolean = coroutineScope {
        // First call with preview = true
        val p1 = setDisplaySettings(height, depth, preview = true)
        if (!p1) return@coroutineScope false
        delay(1500)
        // Second call with preview = false to permanently commit
        setDisplaySettings(height, depth, preview = false)
    }

    // notification protocol (0x4B / 0x4C / 0x4F) --------------------------------------------------

    /** Wake/mode sync (`39 05 00 <seq> 01`): the lens repaints the dashboard after this. */
    suspend fun wakeSync(): Boolean {
        sendBothSequential(WakeSyncPacket(wakeSeq++ and 0xFF))
        return true
    }

    suspend fun sendDashboardTimeWeather(bytes: ByteArray): Boolean = bleTxMutex.withLock {
        val packet = DashboardTimeWeatherPacket(bytes)
        val lAck = left.sendRequestForResponse(packet, 500L)
        val rAck = right.sendRequestForResponse(packet, 500L)
        val lHex = lAck?.bytes?.joinToString(" ") { "%02x".format(it) } ?: "none"
        val rHex = rAck?.bytes?.joinToString(" ") { "%02x".format(it) } ?: "none"
        Log.i("G1", "sendDashboardTimeWeather(${bytes.size}B): L=[$lHex] R=[$rHex]")
        lAck != null && rAck != null
    }

    suspend fun sendDashboardNudge(bytes: ByteArray): Boolean =
        sendBothSequential(DashboardNudgePacket(bytes), timeoutMs = 400L)

    suspend fun sendDashboardContent(bytes: ByteArray): Boolean =
        sendBothSequential(DashboardContentPacket(bytes), timeoutMs = 400L)

    suspend fun sendDashboardLayout(bytes: ByteArray): Boolean =
        sendBothSequential(DashboardLayoutPacket(bytes), timeoutMs = 400L)

    suspend fun sendDashboardSettings(json: String): Boolean =
        sendBothSequential(DashboardSettingsPacket(json), timeoutMs = 400L)

    suspend fun sendDashboardQuickNote(bytes: ByteArray): Boolean =
        sendBothSequential(DashboardQuickNotePacket(bytes))

    suspend fun sendNotification(
        msgId: Int,
        title: String,
        message: String,
        appIdentifier: String = "com.jstar.g1companion",
        displayName: String = "G1 App"
    ): Boolean = coroutineScope {
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val timeS = System.currentTimeMillis() / 1000

        val ncsObj = JSONObject().apply {
            put("msg_id", msgId)
            put("action", 0)
            put("app_identifier", appIdentifier)
            put("title", title)
            put("subtitle", "")
            put("message", message)
            put("time_s", timeS)
            put("date", dateStr)
            put("display_name", displayName)
        }
        val rootObj = JSONObject().apply {
            put("ncs_notification", ncsObj)
        }

        val jsonStr = rootObj.toString()
        val jsonBytes = jsonStr.toByteArray(Charsets.UTF_8)
        val maxChunkSize = 180
        val chunkCount = (jsonBytes.size + maxChunkSize - 1) / maxChunkSize

        Log.i("G1", "sendNotification: msg_id=$msgId, bytes=${jsonBytes.size}, chunks=$chunkCount. Payload: $jsonStr")

        for (chunkIndex in 0 until chunkCount) {
            val start = chunkIndex * maxChunkSize
            val end = minOf(start + maxChunkSize, jsonBytes.size)
            val chunkData = jsonBytes.copyOfRange(start, end)

            val packet = SendNotificationChunkPacket(
                chunkCount = chunkCount,
                chunkIndex = chunkIndex,
                payload = chunkData
            )
            val response = left.sendRequestForResponse(packet)
            if (response == null) {
                Log.e("G1", "Failed to send notification chunk ${chunkIndex + 1} of $chunkCount")
                return@coroutineScope false
            }
            delay(20)
        }
        true
    }

    suspend fun clearNotification(msgId: Int): Boolean = coroutineScope {
        val packet = ClearNotificationPacket(msgId)
        left.sendRequest(packet)
    }

    suspend fun setNotificationAutoDisplay(enabled: Boolean, timeoutSeconds: Int): Boolean = coroutineScope {
        val packet = SetNotificationAutoDisplayPacket(enabled, timeoutSeconds)
        sendBothParallel(packet)
        true
    }

    // teleprompter protocol (0x09 / 0x24 / 0x25) --------------------------------------------------

    private var teleprompterSeq = 0

    /**
     * Enters the native FW 1.6.6 teleprompter session:
     * 1. Closed-loop `WAKE_SYNC` (0x39) + `SESSION_INIT` (0x50)
     * 2. Sends initial window text in 1-based chunks (`0x09 sub=0x01`) with `L -> ACK -> R -> ACK`
     *    carrying the exact mode flag (`0x80` Auto / `0x81` Manual / `0x82` AI) and progress %.
     */
    suspend fun startNativeTeleprompt(
        windowText: String,
        mode: TeleprompterModeWire = TeleprompterModeWire.AUTO,
        progressPercent: Int = 0
    ): Boolean {
        teleprompterSeq = 0
        wakeAndInitSession()
        val chunks = TeleprompterChunker.splitWindow(windowText)
        var allOk = true
        chunks.forEachIndexed { idx, chunk ->
            val pkt = TeleprompterInitChunkPacket(
                seq = teleprompterSeq++ and 0xFF,
                totalChunks = chunks.size,
                chunkIndex = idx + 1,
                mode = mode,
                progressPercent = progressPercent,
                text = chunk
            )
            if (!sendBothSequential(pkt, timeoutMs = 700L)) allOk = false
        }
        Log.i("G1", "startNativeTeleprompt(mode=$mode, pct=$progressPercent, chunks=${chunks.size}): ok=$allOk")
        return allOk
    }

    /**
     * Updates the native FW 1.6.6 teleprompter window:
     * - Auto / AI mode: `subcmd = 0x07`
     * - Manual mode:    `subcmd = 0x03`
     */
    suspend fun updateNativeTeleprompt(
        windowText: String,
        manual: Boolean = false,
        progressPercent: Int = 0
    ): Boolean {
        val chunks = TeleprompterChunker.splitWindow(windowText)
        var allOk = true
        chunks.forEachIndexed { idx, chunk ->
            val pkt = TeleprompterUpdateChunkPacket(
                seq = teleprompterSeq++ and 0xFF,
                manual = manual,
                totalChunks = chunks.size,
                chunkIndex = idx + 1,
                progressPercent = progressPercent,
                text = chunk
            )
            if (!sendBothSequential(pkt, timeoutMs = 700L)) allOk = false
        }
        return allOk
    }

    /** Sends native Pause (`0x24 ... 06 01 ... 03`) or Resume (`0x24 ... 06 00 ... 04`) to both stems. */
    suspend fun setTeleprompterPaused(paused: Boolean): Boolean {
        val pkt = TeleprompterPausePacket(seq = teleprompterSeq++ and 0xFF, paused = paused)
        return sendBothSequential(pkt, timeoutMs = 500L)
    }

    /** Sends the 2-second Right-stem heartbeat (`25 06 00 <seq> 04 <seq>`). */
    suspend fun sendTeleprompterHeartbeat(): Boolean {
        val pkt = TeleprompterTickPacket(seq = teleprompterSeq++ and 0xFF)
        return sendRightAck(pkt, timeoutMs = 450L)
    }

    /** Exits native FW 1.6.6 teleprompter cleanly (`09 06 00 <seq> 05 01` L -> ACK -> R -> ACK). */
    suspend fun stopNativeTeleprompt(): Boolean {
        val pkt = TeleprompterNativeExitPacket(seq = teleprompterSeq++ and 0xFF)
        return sendBothSequential(pkt, timeoutMs = 500L)
    }

    suspend fun startNativeTeleprompt(): Boolean {
        // Wake both stems and clear silent mode / a leftover native mode. The firmware ignores
        // SESSION_INIT when a session is already open, so a missing ACK must not abort the start.
        val (lWake, rWake) = bleTxMutex.withLock {
            val pkt = WakeSyncPacket(wakeSeq++ and 0xFF)
            val lAck = left.sendRequestForResponse(pkt, 500L)
            val rAck = right.sendRequestForResponse(pkt, 500L)
            Pair(lAck, rAck)
        }
        val lState = lWake?.bytes?.getOrNull(5)?.toInt()?.and(0xFF) ?: -1
        val rState = rWake?.bytes?.getOrNull(5)?.toInt()?.and(0xFF) ?: -1
        Log.d("G1", "startNativeTeleprompt: WAKE_SYNC L=0x%02x R=0x%02x".format(lState, rState))
        if (lState == 0x07 || rState == 0x07) {
            setSilentMode(false)
            delay(200L)
        }
        if (lState != 0x00 || rState != 0x00) {
            stopDisplaying()
            delay(200L)
        }
        val initAck = bleTxMutex.withLock {
            right.sendRequestForResponse(SessionInitPacket(), 900L)
        }
        Log.d("G1", "startNativeTeleprompt: SESSION_INIT ack=${initAck != null}")
        return true
    }

    suspend fun initTeleprompter(text: String): Boolean = coroutineScope {
        val packet = TeleprompterInitPacket(text)
        sendBothParallel(packet)
        true
    }

    suspend fun setTeleprompterPosition(position: Int): Boolean = coroutineScope {
        val packet = TeleprompterSetPositionPacket(position)
        sendBothParallel(packet)
        true
    }

    suspend fun updateTeleprompterText(text: String): Boolean = coroutineScope {
        val packet = TeleprompterUpdateTextPacket(text)
        sendBothParallel(packet)
        true
    }

    suspend fun sendTeleprompterNone(): Boolean = coroutineScope {
        val packet = TeleprompterNonePacket()
        sendBothParallel(packet)
        true
    }

    suspend fun exitTeleprompter(): Boolean = coroutineScope {
        val packet = TeleprompterExitPacket()
        sendBothParallel(packet)
        true
    }

    // teleprompter (0x09) - frame layout captured from the original app -----------------------

    /** Loads one page (line) of the script. Command `01 02`, flags `80 00`, as the original sends. */
    suspend fun teleprompterPage(
        seq: Int,
        page: Int,
        text: String,
        lines: Int = 1,
        flags: Int = 0x8000
    ): Boolean = coroutineScope {
        val packet = TeleprompterPagePacket(seq, page, lines, flags, text)
        sendBothParallel(packet)
        true
    }

    /** Pushes a seven-line scroll window. Command `07 02`, flags `00 00`. */
    suspend fun teleprompterWindow(seq: Int, page: Int, lines: Int, text: String): Boolean = coroutineScope {
        val packet = TeleprompterWindowPacket(seq, page, lines, text)
        sendBothParallel(packet)
        true
    }

    /** Scroll progress tick (`25 04`) - the original sends it to the right stem every ~2 s. */
    suspend fun teleprompterTick(seq: Int): Boolean = coroutineScope {
        val packet = TeleprompterTickPacket(seq)
        awaitAll(
            async { right.sendRequest(packet) }
        )
        true
    }

    suspend fun displayBitmap(bmp: ByteArray): Boolean = bleTxMutex.withLock {
        coroutineScope {
            // Upload both eyes first, then commit both CRCs back-to-back. Sending the CRC per eye
            // right after its own upload made the two lenses render at different times (the classic
            // left/right desync); the CRC is what makes the firmware display the stored bitmap.
            suspend fun uploadToDevice(device: G1Device) {
                var offset = 0
                var seq = 0

                while (offset < bmp.size) {
                    val length = minOf(BMP_PACKET_DATA_SIZE, bmp.size - offset)
                    val chunk = bmp.copyOfRange(offset, offset + length)

                    device.sendRequest(SendBitmapPacket(seq % 256, chunk, seq == 0))

                    offset += length
                    seq++

                    // Give BLE time to transmit so we don't overflow the local TX queue.
                    delay(10)
                }

                // EOF marker; waits for the stem to acknowledge the complete image.
                device.sendRequestForResponse(BitmapEndPacket())
            }

            awaitAll(
                async { uploadToDevice(left) },
                async { uploadToDevice(right) }
            )

            val crc32 = CRC32()
            crc32.update(BMP_STORAGE_ADDRESS)
            crc32.update(bmp)
            val crc = BitmapCrcPacket(crc32.value)
            // Commit together so both lenses flip in the same frame window.
            left.sendRequest(crc)
            right.sendRequest(crc)
        }

        // G1 firmware automatically turns off the right-eye mic (0x0E) when switching to BMP display mode;
        // re-assert 0x0E 01 immediately so Thai/foreign BMP streaming never kills the G1 mic!
        if (micWantedEnabled) {
            delay(80L)
            val reEnabled = right.sendRequestForResponse(MicControlPacket(true), 350L) != null
            Log.d("G1", "Re-asserted G1 mic (0x0E 01) after displayBitmap: ok=$reEnabled")
        }
        true
    }

    // =============================================================================================
    // VERIFIED FW 1.6.6 NATIVE PROTOCOLS (L -> ACK -> R -> ACK SEQUENTIAL TRANSPORT)
    // =============================================================================================

    private val bleTxMutex = Mutex()
    @Volatile private var micWantedEnabled = false
    private var wakeSeq = 0
    private var translateSeq = 0
    private var transcribeSeq = 0
    private var evenAISeq = 0
    private var evenAIHbSeq = 0
    private var navSeq = 0
    private var navHbSeq = 1

    /**
     * Sends the same fire-and-forget packet to both stems at once.
     *
     * Fifteen methods used to spell this out with an inline `awaitAll(async …)` block.
     */
    private suspend fun sendBothParallel(packet: OutgoingPacket): Boolean = coroutineScope {
        awaitAll(
            async { left.sendRequest(packet) },
            async { right.sendRequest(packet) }
        ).all { it }
    }

    /**
     * Golden Flow-Control Rule: Send to Left -> wait for ACK -> send to Right -> wait for ACK.
     * Prevents BLE buffer contention and OLED glitches while achieving ~110ms round-trip.
     */
    private suspend fun sendBothSequential(packet: OutgoingPacket, timeoutMs: Long = 500L): Boolean =
        bleTxMutex.withLock {
            val lAck = left.sendRequestForResponse(packet, timeoutMs)
            val rAck = right.sendRequestForResponse(packet, timeoutMs)
            Log.d("G1", "sendBothSequential(${packet.type}): L=${lAck != null} R=${rAck != null}")
            lAck != null && rAck != null
        }

    private suspend fun sendRightAck(packet: OutgoingPacket, timeoutMs: Long = 350L): Boolean =
        bleTxMutex.withLock {
            val rAck = right.sendRequestForResponse(packet, timeoutMs)
            Log.d("G1", "sendRightAck(${packet.type}): R=${rAck != null}")
            rAck != null
        }

    suspend fun setMicEnabled(enabled: Boolean): Boolean {
        micWantedEnabled = enabled
        return sendRightAck(MicControlPacket(enabled))
    }

    /**
     * Closed-loop FW 1.6.6 session handshake:
     * Polls WAKE_SYNC (0x39) until both stems report 0x00 (idle/ready), automatically clearing
     * Silent Mode (0x07 -> 03 0A 00) or busy native transitions (0x06/0x0B -> 0x18 Exit),
     * then verifies SESSION_INIT (0x50) returns status 0x01 (accepted).
     */
    private suspend fun wakeAndInitSession(
        maxAttempts: Int = 6,
        initTimeoutMs: Long = 450L
    ): Boolean {
        for (attempt in 1..maxAttempts) {
            val (lWake, rWake) = bleTxMutex.withLock {
                val pkt = WakeSyncPacket(wakeSeq++ and 0xFF)
                val lAck = left.sendRequestForResponse(pkt, 500L)
                val rAck = right.sendRequestForResponse(pkt, 500L)
                Pair(lAck, rAck)
            }
            val lState = lWake?.bytes?.getOrNull(5)?.toInt()?.and(0xFF) ?: -1
            val rState = rWake?.bytes?.getOrNull(5)?.toInt()?.and(0xFF) ?: -1
            Log.d("G1", "wakeAndInitSession[$attempt]: WAKE_SYNC L=0x%02x R=0x%02x".format(lState, rState))

            if (lState == 0x00 && rState == 0x00) {
                val initAck = bleTxMutex.withLock {
                    right.sendRequestForResponse(SessionInitPacket(), initTimeoutMs)
                }
                val initStatus = initAck?.bytes?.getOrNull(5)?.toInt()?.and(0xFF) ?: -1
                Log.d("G1", "wakeAndInitSession[$attempt]: SESSION_INIT status=0x%02x".format(initStatus))
                if (initStatus == 0x01) {
                    return true
                }
            }

            if (lState == 0x07 || rState == 0x07) {
                Log.i("G1", "wakeAndInitSession[$attempt]: Silent Mode active (0x07) -> forcing OFF")
                setSilentMode(false)
            } else {
                Log.i("G1", "wakeAndInitSession[$attempt]: Glasses busy (L=0x%02x R=0x%02x) -> sending Silent OFF + Exit".format(lState, rState))
                setSilentMode(false)
                stopDisplaying()
            }
            delay(250L)
        }
        sendBothSequential(WakeSyncPacket(wakeSeq++ and 0xFF))
        return sendRightAck(SessionInitPacket())
    }

    // --- 1. Native Split-Pane Translate (0x39 + 0x50 + 0x1C + 0x0F / 0x0D) ---

    suspend fun startNativeTranslate(srcLang: Int = 0x02, dstLang: Int = 0x02): Boolean {
        translateSeq = 0
        wakeAndInitSession()
        sendBothSequential(TranslateSetLangPacket(srcLang, dstLang))
        val clearSeq = translateSeq++ and 0xFF
        sendBothSequential(TranslateTopTextPacket(clearSeq, "\r"))
        sendBothSequential(TranslateBottomTextPacket(clearSeq, "\r", isClear = true))
        return true
    }

    private fun padForThreeLinePane(text: String): String {
        val normalized = text.replace("\n", "\r").trim('\r')
        if (normalized.isEmpty()) return " \r \r "
        val lineCount = normalized.count { it == '\r' } + 1
        val padLines = (3 - lineCount).coerceAtLeast(0)
        // Top-align with trailing ghost lines so Row 1 stays anchored when Row 2/3 append
        return normalized + "\r ".repeat(padLines)
    }

    suspend fun updateTranslatePair(topText: String, bottomText: String): Boolean {
        val seq = translateSeq++ and 0xFF
        val topOk = sendBothSequential(TranslateTopTextPacket(seq, padForThreeLinePane(topText)))
        val botOk = sendBothSequential(TranslateBottomTextPacket(seq, padForThreeLinePane(bottomText)))
        return topOk && botOk
    }

    suspend fun updateTranslateTop(text: String): Boolean {
        val formatted = padForThreeLinePane(text)
        return sendBothSequential(TranslateTopTextPacket(translateSeq++ and 0xFF, formatted))
    }

    suspend fun updateTranslateBottom(text: String): Boolean {
        val formatted = padForThreeLinePane(text)
        return sendBothSequential(TranslateBottomTextPacket(translateSeq++ and 0xFF, formatted))
    }

    suspend fun stopNativeTranslate(): Boolean {
        return sendRightAck(ExitRequestPacket())
    }

    /**
     * Light wake for the translate HUD: poll WAKE_SYNC and re-assert the language pair, without the
     * destructive Exit / Silent-Mode fallbacks of [wakeAndInitSession]. Safe to call while the
     * glasses microphone is streaming - a full session re-init drops audio packets on the floor.
     */
    suspend fun resumeNativeTranslate(srcLang: Int = 0x02, dstLang: Int = 0x02): Boolean {
        val woke = sendBothSequential(WakeSyncPacket(wakeSeq++ and 0xFF))
        val lang = sendBothSequential(TranslateSetLangPacket(srcLang, dstLang))
        return woke && lang
    }

    // --- 2. Native Transcribe (0x39 + 0x50 + 0x52 + 0x53) ---

    suspend fun startNativeTranscribe(): Boolean {
        transcribeSeq = 0
        wakeAndInitSession()
        return sendBothSequential(TranscribeControlPacket(transcribeSeq++ and 0xFF, 0x01))
    }

    suspend fun updateTranscribeBoth(part1: String, part2: String, isFirstFrame: Boolean = false): Boolean {
        val p1 = sendBothSequential(TranscribeTextPacket(transcribeSeq++ and 0xFF, part1, 2, 1, isFirstFrame))
        val p2 = sendBothSequential(TranscribeTextPacket(transcribeSeq++ and 0xFF, part2, 2, 2, isFirstFrame))
        return p1 && p2
    }

    suspend fun updateTranscribePart2Only(part2: String): Boolean {
        return sendBothSequential(TranscribeTextPacket(transcribeSeq++ and 0xFF, part2, 2, 2, false))
    }

    suspend fun sendTranscribeHeartbeat(): Boolean {
        return sendBothSequential(TranscribeHeartbeatPacket(transcribeSeq++ and 0xFF))
    }

    suspend fun stopNativeTranscribe(): Boolean {
        return sendBothSequential(TranscribeControlPacket(transcribeSeq++ and 0xFF, 0x00))
    }

    // --- 3. Native Even AI (0x56 + 0x54 + 0x55) ---

    suspend fun startNativeEvenAI(): Boolean {
        evenAISeq = 0
        evenAIHbSeq = 0
        // Ensure glasses aren't stuck in Silent Mode (0x07) after a Triple-Tap trigger
        for (attempt in 1..4) {
            val (lWake, rWake) = bleTxMutex.withLock {
                val pkt = WakeSyncPacket(wakeSeq++ and 0xFF)
                Pair(
                    left.sendRequestForResponse(pkt, 400L),
                    right.sendRequestForResponse(pkt, 400L)
                )
            }
            // A timeout (null response) must not look like the clean state 0x00: `?: 0` made a
            // silent stem pass the "already clean" check and skipped the clearing step entirely.
            // -1 matches startNativeTeleprompt(), which encodes "no answer" the same way (B-6).
            val lState = lWake?.bytes?.getOrNull(5)?.toInt()?.and(0xFF) ?: -1
            val rState = rWake?.bytes?.getOrNull(5)?.toInt()?.and(0xFF) ?: -1
            if (lState == 0x00 && rState == 0x00) break
            Log.i("G1", "startNativeEvenAI[$attempt]: clearing glasses state L=0x%02x R=0x%02x".format(lState, rState))
            setSilentMode(false)
            if (lState != 0x07 && rState != 0x07) stopDisplaying()
            delay(250L)
        }
        sendBothSequential(EvenAIPrepPacket())
        sendBothSequential(EvenAIStatePacket(evenAISeq++ and 0xFF, 0x03)) // Listening
        return true
    }

    suspend fun setEvenAIThinking(): Boolean {
        return sendBothSequential(EvenAIStatePacket(evenAISeq++ and 0xFF, 0x01))
    }

    suspend fun initEvenAIDisplay(): Boolean {
        return sendBothSequential(EvenAIDisplayInitPacket(evenAISeq++ and 0xFF))
    }

    suspend fun streamEvenAIText(text: String): Boolean {
        return sendBothSequential(EvenAIStreamTextPacket(evenAISeq++ and 0xFF, "$text\n"))
    }

    suspend fun sendEvenAIHeartbeat(): Boolean {
        return sendBothSequential(EvenAIHeartbeatPacket(evenAIHbSeq++ and 0xFF))
    }

    suspend fun stopNativeEvenAI(): Boolean {
        return sendBothSequential(EvenAIStatePacket(evenAISeq++ and 0xFF, 0x00))
    }

    // --- 4. Native Navigate (0x39 + 0x50 + 0x0A) ---

    suspend fun startNativeNavigate(): Boolean {
        navSeq = 0
        navHbSeq = 1
        wakeAndInitSession()
        delay(80)
        val first = sendBothSequential(NavigateStartPacket(navSeq++ and 0xFF), timeoutMs = 800L)
        if (!first) {
            delay(100)
            return sendBothSequential(NavigateStartPacket(navSeq++ and 0xFF), timeoutMs = 800L)
        }
        return true
    }

    suspend fun updateNavigateTurnInfo(
        turnIcon: G1TurnIcon,
        distanceValue: Int,
        distanceUnit: G1DistanceUnit,
        etaText: String,
        remainingText: String,
        streetName: String
    ): Boolean {
        val pkt = NavigateTurnInfoPacket(
            seq = navSeq++ and 0xFF,
            turnIcon = turnIcon,
            distanceValue = distanceValue,
            distanceUnit = distanceUnit,
            etaText = etaText,
            remainingText = remainingText,
            streetName = streetName
        )
        return sendBothSequential(pkt)
    }

    suspend fun sendNavigateMiniMap(payload: ByteArray, chunkSize: Int = 185): Boolean = coroutineScope {
        if (payload.isEmpty()) return@coroutineScope false
        val totalChunks = (payload.size + chunkSize - 1) / chunkSize
        val packets = (0 until totalChunks).map { idx ->
            val start = idx * chunkSize
            val end = minOf(start + chunkSize, payload.size)
            NavigateMiniMapChunkPacket(
                seq = navSeq++ and 0xFF,
                totalChunks = totalChunks,
                chunkIndex = idx + 1, // Official FW 1.6.6 uses 1-based chunk indices (01 00 .. total)
                data = payload.copyOfRange(start, end)
            )
        }
        bleTxMutex.withLock {
            val results = awaitAll(
                async {
                    packets.forEachIndexed { i, pkt ->
                        if (i == packets.lastIndex) {
                            left.sendRequestForResponse(pkt, 600L)
                        } else {
                            left.sendRequest(pkt)
                            delay(40)
                        }
                    }
                    true
                },
                async {
                    packets.forEachIndexed { i, pkt ->
                        if (i == packets.lastIndex) {
                            right.sendRequestForResponse(pkt, 600L)
                        } else {
                            right.sendRequest(pkt)
                            delay(40)
                        }
                    }
                    true
                }
            )
            results.all { it }
        }
    }

    suspend fun sendNavigateOverview(payload: ByteArray, chunkSize: Int = 185): Boolean = coroutineScope {
        if (payload.isEmpty()) return@coroutineScope false
        val totalChunks = (payload.size + chunkSize - 1) / chunkSize
        val packets = (0 until totalChunks).map { idx ->
            val start = idx * chunkSize
            val end = minOf(start + chunkSize, payload.size)
            NavigateOverviewChunkPacket(
                seq = navSeq++ and 0xFF,
                totalChunks = totalChunks,
                chunkIndex = idx + 1,
                data = payload.copyOfRange(start, end)
            )
        }
        bleTxMutex.withLock {
            val results = awaitAll(
                async {
                    packets.forEachIndexed { i, pkt ->
                        if (i == packets.lastIndex) {
                            left.sendRequestForResponse(pkt, 600L)
                        } else {
                            left.sendRequest(pkt)
                            delay(40)
                        }
                    }
                    true
                },
                async {
                    packets.forEachIndexed { i, pkt ->
                        if (i == packets.lastIndex) {
                            right.sendRequestForResponse(pkt, 600L)
                        } else {
                            right.sendRequest(pkt)
                            delay(40)
                        }
                    }
                    true
                }
            )
            results.all { it }
        }
    }

    suspend fun sendNavigateHeartbeat(): Boolean {
        return sendRightAck(NavigateHeartbeatPacket(navSeq++ and 0xFF, navHbSeq++ and 0xFF))
    }

    suspend fun stopNativeNavigate(): Boolean {
        return sendBothSequential(NavigateExitPacket(navSeq++ and 0xFF))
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
            // Without BLUETOOTH_SCAN permission startScan throws; a bare call also left the
            // timeout runnable alive after the flow was closed.
            try {
                scanner.startScan(listOf(), settings, callback)
            } catch (e: Exception) {
                Log.e("G1", "BLE scan failed to start: ${e.message}")
                close(e)
                return@callbackFlow
            }
            val handler = Handler(Looper.getMainLooper())
            val stopRunnable = Runnable {
                runCatching { scanner.stopScan(callback) }
                trySendBlocking(null)
                close()
            }
            handler.postDelayed(stopRunnable, duration.inWholeMilliseconds)
            awaitClose {
                handler.removeCallbacks(stopRunnable)
                runCatching { scanner.stopScan(callback) }
            }
        }

        /**
         * Discovers individual G1 stems (not just complete pairs) for the scan sheet.
         *
         * Emits the running list of stems seen during [duration], newest signal last. Used purely for
         * display: pairing still goes through [find], which needs both stems of one pair id.
         */
        @SuppressLint("MissingPermission")
        fun discoverStems(duration: Duration): Flow<List<G1DiscoveredStem>> = callbackFlow {
            val scanner = BluetoothLeScannerCompat.getScanner()
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .setReportDelay(0)
                .build()
            val seen = linkedMapOf<String, G1DiscoveredStem>()
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    val name = result.device.name ?: return
                    if (!name.startsWith(DEVICE_NAME_PREFIX)) return
                    val parts = name.split("_")
                    val stem = G1DiscoveredStem(
                        address = result.device.address,
                        name = name,
                        pairId = parts.getOrNull(1).orEmpty(),
                        side = parts.getOrNull(2).orEmpty(),
                        rssi = result.rssi
                    )
                    seen[stem.address] = stem
                    trySend(seen.values.toList())
                }

                override fun onBatchScanResults(results: List<ScanResult>) {
                    results.forEach { onScanResult(0, it) }
                }
            }
            try {
                scanner.startScan(listOf(), settings, callback)
            } catch (e: Exception) {
                Log.e("G1", "BLE stem scan failed to start: ${e.message}")
                close(e)
                return@callbackFlow
            }
            val handler = Handler(Looper.getMainLooper())
            val stopRunnable = Runnable {
                runCatching { scanner.stopScan(callback) }
                close()
            }
            handler.postDelayed(stopRunnable, duration.inWholeMilliseconds)
            awaitClose {
                // `stop` used to be captured and ignored, so the timeout kept firing after close.
                handler.removeCallbacks(stopRunnable)
                runCatching { scanner.stopScan(callback) }
            }
        }
    }
}

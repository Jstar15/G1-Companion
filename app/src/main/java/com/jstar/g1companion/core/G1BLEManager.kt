package com.jstar.g1companion.core

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.content.Context
import android.util.Log
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import no.nordicsemi.android.ble.BleManager
import no.nordicsemi.android.ble.ConnectionPriorityRequest
import no.nordicsemi.android.ble.data.Data
import kotlin.time.Duration.Companion.milliseconds
import no.nordicsemi.android.ble.ktx.suspend
import no.nordicsemi.android.ble.observer.ConnectionObserver
import java.util.UUID

private fun Data.toByteArray(): ByteArray {
    val array = ByteArray(this.size())
    (0..this.size()-1).forEach {
        array[it] = this.getByte(it)!!
    }
    return array
}

@SuppressLint("MissingPermission")
internal class G1BLEManager(context: Context): BleManager(context) {

    private val writableConnectionState = MutableStateFlow<G1.ConnectionState>(G1.ConnectionState.CONNECTING)
    val connectionState = writableConnectionState.asStateFlow()

    /**
     * Bounded: the previous unbounded flow spawned a Main-dispatched coroutine for every LC3
     * packet (~100/s per stem) and could queue without limit if a collector fell behind.
     */
    private val writableIncoming = MutableSharedFlow<IncomingPacket>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val incoming = writableIncoming.asSharedFlow()

    private var deviceGatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var readCharacteristic: BluetoothGattCharacteristic? = null

    override fun initialize() {
        // Both of these are requests that still have to be queued; calling them bare did nothing,
        // so the bond prompt and the notification subscription were never actually issued.
        createBondInsecure().enqueue()
        requestMtu(251)
            .with { device, mtu -> Log.i("G1BLEManager", "MTU changed to $mtu") }
            .enqueue()
        setConnectionObserver(object: ConnectionObserver {
            override fun onDeviceConnecting(device: BluetoothDevice) {
                writableConnectionState.value = G1.ConnectionState.CONNECTING
            }

            override fun onDeviceConnected(device: BluetoothDevice) {
                // EMPTY
            }

            override fun onDeviceFailedToConnect(
                device: BluetoothDevice,
                reason: Int
            ) {
                writableConnectionState.value = G1.ConnectionState.ERROR
            }

            override fun onDeviceReady(device: BluetoothDevice) {
                writableConnectionState.value = G1.ConnectionState.CONNECTED
            }

            override fun onDeviceDisconnecting(device: BluetoothDevice) {
                writableConnectionState.value = G1.ConnectionState.DISCONNECTING
            }

            override fun onDeviceDisconnected(
                device: BluetoothDevice,
                reason: Int
            ) {
                writableConnectionState.value = G1.ConnectionState.DISCONNECTED
            }
        })
        setNotificationCallback(
            readCharacteristic
        ).with { device, data ->
            val bytes = data.toByteArray()
            val packet = IncomingPacket.fromBytes(bytes)
            if(packet == null) {
                Log.d("G1BLEManager", "UNKNOWN PKT from ${device.address}: ${bytes.map { String.format("%02x", it) }.joinToString(" ")}")
            } else {
                if (packet !is MicDataPacket) {
                    Log.d("G1BLEManager", "RCV PKT from ${device.address}: $packet")
                } else {
                    // Log every 100th mic packet to avoid log spam
                    if (System.currentTimeMillis() % 100 == 0L) {
                        Log.d("G1BLEManager", "RCV MIC from ${device.address}")
                    }
                }
                writableIncoming.tryEmit(packet)
            }
        }
        enableNotifications(readCharacteristic).enqueue()
    }

    //

    fun highSpeedMode() {
        requestMtu(251).enqueue()
        requestConnectionPriority(ConnectionPriorityRequest.CONNECTION_PRIORITY_HIGH).enqueue()
    }

    suspend fun send(packet: OutgoingPacket): Boolean {
        val char = writeCharacteristic ?: return false
        val bytes = packet.bytes
        val writeType = if (packet.type == OutgoingPacketType.SEND_BMP || 
            packet.type == OutgoingPacketType.SEND_BMP_CRC || 
            (char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }

        var attemptsRemaining = 2
        var success: Boolean = false
        while(!success && attemptsRemaining > 0) {
            attemptsRemaining--
            success = try {
                writeCharacteristic(char, bytes, writeType)
                    .split()
                    .suspend()
                true
            } catch (e: kotlinx.coroutines.CancellationException) {
                // A cancelled send must stay cancelled; swallowing it looked like a write failure
                // and made the caller retry a packet whose scope was already gone.
                throw e
            } catch (e: Exception) {
                Log.w(
                    "G1BLEManager",
                    "BLE write failed for ${packet.type} ($attemptsRemaining retries left): ${e.message}"
                )
                if (attemptsRemaining > 0) delay(50.milliseconds) // Recovery gap
                false
            }
        }
        return success
    }

    //

    override fun getMinLogPriority(): Int {
        return Log.VERBOSE
    }
    override fun log(priority: Int, message: String) {
        Log.println(priority, "G1BLEManager", message)
    }

    //

    override fun isRequiredServiceSupported(gatt: BluetoothGatt): Boolean {
        val service = gatt.getService(UUID.fromString(UART_SERVICE_UUID))
        if(service != null) {
            val write = service.getCharacteristic(UUID.fromString(UART_WRITE_CHARACTERISTIC_UUID))
            if(write != null) {
                val read = service.getCharacteristic(UUID.fromString(UART_READ_CHARACTERISTIC_UUID))
                if(read != null) {
                    writeCharacteristic = write
                    readCharacteristic = read
                    deviceGatt = gatt
                    gatt.setCharacteristicNotification(read, true)
                    return true
                }
            }
        }
        return false
    }


    override fun onServicesInvalidated() {
        writeCharacteristic = null
        readCharacteristic = null
        // The GATT object is dead too; keeping the reference let later code compare against (or
        // use) a closed BluetoothGatt.
        deviceGatt = null
        writableConnectionState.value = G1.ConnectionState.DISCONNECTED
    }
}

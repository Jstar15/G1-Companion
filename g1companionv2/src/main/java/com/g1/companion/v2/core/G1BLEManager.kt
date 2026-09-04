package com.g1.companion.v2.core

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import no.nordicsemi.android.ble.BleManager
import no.nordicsemi.android.ble.ConnectionPriorityRequest
import no.nordicsemi.android.ble.data.Data
import no.nordicsemi.android.ble.ktx.suspend
import no.nordicsemi.android.ble.observer.ConnectionObserver
import java.util.UUID

private fun Data.toByteArray(): ByteArray {
    val array = ByteArray(this.size())
    for (i in 0 until this.size()) {
        array[i] = this.getByte(i)!!
    }
    return array
}

@SuppressLint("MissingPermission")
internal class G1BLEManager(
    context: Context,
    private val coroutineScope: CoroutineScope
) : BleManager(context) {

    private val writableConnectionState = MutableStateFlow(G1.ConnectionState.CONNECTING)
    val connectionState = writableConnectionState.asStateFlow()

    private val writableIncoming = MutableSharedFlow<IncomingPacket>()
    val incoming = writableIncoming.asSharedFlow()

    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var readCharacteristic: BluetoothGattCharacteristic? = null

    override fun initialize() {
        createBondInsecure()
        requestMtu(251).enqueue()
        setConnectionObserver(object : ConnectionObserver {
            override fun onDeviceConnecting(device: BluetoothDevice) {
                writableConnectionState.value = G1.ConnectionState.CONNECTING
            }
            override fun onDeviceConnected(device: BluetoothDevice) {}
            override fun onDeviceFailedToConnect(device: BluetoothDevice, reason: Int) {
                writableConnectionState.value = G1.ConnectionState.ERROR
            }
            override fun onDeviceReady(device: BluetoothDevice) {
                writableConnectionState.value = G1.ConnectionState.CONNECTED
            }
            override fun onDeviceDisconnecting(device: BluetoothDevice) {
                writableConnectionState.value = G1.ConnectionState.DISCONNECTING
            }
            override fun onDeviceDisconnected(device: BluetoothDevice, reason: Int) {
                writableConnectionState.value = G1.ConnectionState.DISCONNECTED
            }
        })

        setNotificationCallback(readCharacteristic).with { device, data ->
            val bytes = data.toByteArray()
            val packet = IncomingPacketType.fromBytes(bytes)
            if (packet != null) {
                coroutineScope.launch {
                    writableIncoming.emit(packet)
                }
            }
        }
        enableNotifications(readCharacteristic).enqueue()
    }

    override fun isRequiredServiceSupported(gatt: BluetoothGatt): Boolean {
        val service = gatt.getService(UUID.fromString(UART_SERVICE_UUID)) ?: return false
        writeCharacteristic = service.getCharacteristic(UUID.fromString(UART_WRITE_CHARACTERISTIC_UUID))
        readCharacteristic = service.getCharacteristic(UUID.fromString(UART_READ_CHARACTERISTIC_UUID))
        return writeCharacteristic != null && readCharacteristic != null
    }

    override fun onServicesInvalidated() {
        writeCharacteristic = null
        readCharacteristic = null
    }

    fun highSpeedMode() {
        requestMtu(251).enqueue()
        requestConnectionPriority(ConnectionPriorityRequest.CONNECTION_PRIORITY_HIGH).enqueue()
    }

    suspend fun send(packet: OutgoingPacket): Boolean {
        val char = writeCharacteristic ?: return false
        val writeType = if (packet.type == OutgoingPacketType.SEND_BMP ||
            packet.type == OutgoingPacketType.SEND_BMP_CRC ||
            (char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
        ) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }

        return try {
            writeCharacteristic(char, packet.bytes, writeType).enqueue()
            true
        } catch (e: Exception) {
            false
        }
    }
}

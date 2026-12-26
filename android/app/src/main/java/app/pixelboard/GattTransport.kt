package app.pixelboard

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** One Bluetooth LE connection. [connect], [write] and [receive] block and belong on a background thread. */
@SuppressLint("MissingPermission") // MainActivity asks for the permission before it connects
class GattTransport(
    private val context: Context,
    private val device: BluetoothDevice,
    private val log: (String) -> Unit,
    private val onLost: () -> Unit,
) : Transport {
    private class Operation(val name: String) {
        val status = CompletableFuture<Int>()
    }

    private var gatt: BluetoothGatt? = null
    private var command: BluetoothGattCharacteristic? = null
    private val received = LinkedBlockingQueue<ByteArray>()

    @Volatile private var operation: Operation? = null
    @Volatile private var mtu = 23
    @Volatile private var closed = false
    @Volatile private var ready = false

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            log("Verbindungsstatus $newState (Status $status)")
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                finish(CONNECT, status)
            } else {
                val wasReady = ready
                close()
                if (wasReady) onLost()
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, value: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) mtu = value
            finish(MTU, status)
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = finish(SERVICES, status)

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) =
            finish(NOTIFY, status)

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
            finish(WRITE, status)

        // Android 13 and later calls the first one, older versions the second one.
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) =
            onMessage(value)

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            c.value?.let { onMessage(it.copyOf()) }
        }
    }

    fun connect() {
        run(CONNECT, 12_000) {
            synchronized(this) {
                if (closed) return@run false
                gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                gatt != null
            }
        }
        val g = current()
        try {
            run(MTU, 3_000) { g.requestMtu(517) }
        } catch (e: IOException) {
            if (closed) throw e
            log("MTU-Anfrage fehlgeschlagen: ${e.message}")
        }
        run(SERVICES, 10_000) { g.discoverServices() }
        val characteristics = g.services.flatMap { it.characteristics }
        command = characteristics.firstOrNull { it.uuid == COMMAND_UUID }
            ?: throw IOException("kein iDotMatrix-Panel, Dienste: ${g.services.joinToString { it.uuid.toString() }}")
        characteristics.firstOrNull { it.uuid == MESSAGE_UUID }?.let { subscribe(g, it) }
            ?: log("Kein Rückkanal vorhanden")
        log("Bereit, MTU $mtu")
        synchronized(this) {
            if (closed) throw IOException("getrennt")
            ready = true
        }
    }

    @Suppress("DEPRECATION")
    private fun subscribe(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
        g.setCharacteristicNotification(c, true)
        val descriptor = c.getDescriptor(CLIENT_CONFIG_UUID) ?: return log("Rückkanal ohne Schalter")
        val on = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        run(NOTIFY, 5_000) {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(descriptor, on) == BluetoothStatusCodes.SUCCESS
            } else {
                descriptor.value = on
                g.writeDescriptor(descriptor)
            }
        }
    }

    override fun write(data: ByteArray) {
        log("> ${data.hex()}")
        val g = current()
        val c = command ?: throw IOException("nicht verbunden")
        val withResponse = c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
        val type = if (withResponse) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        val packet = minOf(mtu - 3, MAX_PACKET)
        for (start in data.indices step packet) {
            val part = data.copyOfRange(start, minOf(start + packet, data.size))
            run(WRITE, 5_000) { writePacket(g, c, part, type) }
            if (!withResponse) Thread.sleep(20)
        }
    }

    @Suppress("DEPRECATION")
    private fun writePacket(g: BluetoothGatt, c: BluetoothGattCharacteristic, part: ByteArray, type: Int) =
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(c, part, type) == BluetoothStatusCodes.SUCCESS
        } else {
            c.writeType = type
            c.value = part
            g.writeCharacteristic(c)
        }

    override fun receive(timeoutMs: Long): ByteArray? {
        if (closed) throw IOException("getrennt")
        val message = received.poll(timeoutMs, TimeUnit.MILLISECONDS)
        if (message === END) throw IOException("getrennt")
        return message
    }

    override fun clearReceived() = received.clear()

    /** Ends the connection and wakes up whoever waits for it. */
    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        ready = false
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        operation?.status?.completeExceptionally(IOException("getrennt"))
        received.offer(END)
    }

    @Synchronized
    private fun current() = gatt ?: throw IOException("getrennt")

    private fun onMessage(value: ByteArray) {
        log("< ${value.hex()}")
        received.offer(value)
    }

    private fun finish(name: String, status: Int) {
        operation?.takeIf { it.name == name }?.status?.complete(status)
    }

    private fun run(name: String, timeoutMs: Long, start: () -> Boolean) {
        val op = Operation(name)
        operation = op
        // checked after the operation is visible, so that close() cannot be missed
        if (closed) throw IOException("getrennt")
        if (!start()) throw IOException("$name nicht gestartet")
        val status = try {
            op.status.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            throw IOException("$name: keine Antwort")
        } catch (e: ExecutionException) {
            throw IOException(e.cause?.message ?: "$name fehlgeschlagen")
        }
        if (status != BluetoothGatt.GATT_SUCCESS) throw IOException("$name: Status $status")
    }

    private companion object {
        const val CONNECT = "Verbinden"
        const val MTU = "MTU"
        const val SERVICES = "Dienste lesen"
        const val NOTIFY = "Rückkanal"
        const val WRITE = "Schreiben"
        const val MAX_PACKET = 509
        val END = ByteArray(0)
        val COMMAND_UUID: UUID = UUID.fromString("0000fa02-0000-1000-8000-00805f9b34fb")
        val MESSAGE_UUID: UUID = UUID.fromString("0000fa03-0000-1000-8000-00805f9b34fb")
        val CLIENT_CONFIG_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}

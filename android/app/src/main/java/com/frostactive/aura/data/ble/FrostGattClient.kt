package com.frostactive.aura.data.ble

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.os.Build
import com.frostactive.aura.domain.ble.DeviceMessages
import com.frostactive.aura.domain.ble.FrostLink
import com.frostactive.aura.domain.ble.FrostProtocol
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

class FrostBleException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * One GATT session to the FROST characteristic. Implements [FrostLink] with the protocol's pacing:
 * write-without-response + 80 ms pause, read after a 150 ms pause (frost.py / ble.ts).
 * All operations are serialised through [opLock] because Android allows only one GATT operation at a time.
 */
@SuppressLint("MissingPermission")
class FrostGattClient(
    private val context: Context,
    private val onDisconnected: (unexpected: Boolean, status: Int) -> Unit,
) : FrostLink {
    private val charUuid: UUID = UUID.fromString(FrostProtocol.CHAR_UUID)
    private val opLock = Mutex()

    private var gatt: BluetoothGatt? = null
    private var target: BluetoothDevice? = null
    private var characteristic: BluetoothGattCharacteristic? = null
    @Volatile private var connected = false
    @Volatile private var closedByUs = false
    @Volatile var mtu: Int = 23; private set

    private var connectWaiter: CompletableDeferred<Unit>? = null
    private var mtuWaiter: CompletableDeferred<Int>? = null
    private var readWaiter: CompletableDeferred<ByteArray>? = null
    private var writeWaiter: CompletableDeferred<Int>? = null

    override val isConnected: Boolean get() = connected && characteristic != null
    val maxPayload: Int get() = mtu - 3

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> if (status == BluetoothGatt.GATT_SUCCESS) {
                    connected = true
                    // 40-char JSON chunks + prefix (51 B) do not fit the 20 B default payload: ask for a larger MTU first.
                    if (!g.requestMtu(REQUESTED_MTU)) g.discoverServices()
                } else failConnect(status)
                BluetoothProfile.STATE_DISCONNECTED -> {
                    val wasUp = connected
                    connected = false; characteristic = null
                    val ex = FrostBleException("Aura disconnected. Keep it close and switched on, then connect again.")
                    connectWaiter?.completeExceptionally(ex)
                    mtuWaiter?.completeExceptionally(ex); readWaiter?.completeExceptionally(ex); writeWaiter?.completeExceptionally(ex)
                    g.close(); if (gatt === g) gatt = null
                    if (!closedByUs) onDisconnected(true, status) else if (wasUp) onDisconnected(false, status)
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) mtu = newMtu
            mtuWaiter?.complete(mtu)
            g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) { failConnect(status); return }
            characteristic = g.services.asSequence().mapNotNull { it.getCharacteristic(charUuid) }.firstOrNull()
            if (characteristic == null) {
                connectWaiter?.completeExceptionally(
                    FrostBleException("This device doesn't look like a FROST Aura. Choose your Aura from the list."),
                )
            } else connectWaiter?.complete(Unit)
        }

        @Deprecated("API < 33")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < 33) finishRead(status, c.value ?: ByteArray(0))
        }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            finishRead(status, value)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            writeWaiter?.complete(status)
        }
    }

    private fun finishRead(status: Int, value: ByteArray) {
        if (status == BluetoothGatt.GATT_SUCCESS) readWaiter?.complete(value)
        else readWaiter?.completeExceptionally(FrostBleException(DeviceMessages.NO_ANSWER))
    }

    private fun failConnect(status: Int) {
        connectWaiter?.completeExceptionally(FrostBleException("Couldn't connect to Aura. Move closer and try again."))
        gatt?.let { runCatching { it.disconnect() } }
    }

    /** Connects, negotiates MTU, discovers services and locates the FROST characteristic. */
    suspend fun connect(device: BluetoothDevice, timeoutMs: Long = CONNECT_TIMEOUT_MS) {
        closedByUs = false
        target = device
        val waiter = CompletableDeferred<Unit>().also { connectWaiter = it }
        val g = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        else device.connectGatt(context, false, callback)
        gatt = g ?: throw FrostBleException("Bluetooth could not start the connection.")
        try {
            withTimeout(timeoutMs) { waiter.await() }
        } catch (e: TimeoutCancellationException) {
            close(); throw FrostBleException("Timed out connecting to the device. Make sure it is powered on and nearby.", e)
        } catch (e: Exception) {
            close(); throw if (e is FrostBleException) e else FrostBleException(e.message ?: "Connection failed", e)
        }
    }

    override suspend fun send(command: String) = opLock.withLock {
        val c = requireChar()
        val bytes = command.toByteArray(Charsets.UTF_8)
        if (bytes.size > maxPayload) throw FrostBleException(
            "The connection to Aura is too slow for this. Disconnect, connect again and retry.",
        )
        val waiter = CompletableDeferred<Int>().also { writeWaiter = it }
        val started = if (Build.VERSION.SDK_INT >= 33) {
            gatt?.writeCharacteristic(c, bytes, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION") run {
                c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                c.value = bytes
                gatt?.writeCharacteristic(c) == true
            }
        }
        if (!started) throw FrostBleException("Aura couldn't be reached. Check the connection and try again.")
        // Some stacks never call back for no-response writes: don't fail, just pace.
        withTimeoutOrNull(WRITE_CALLBACK_TIMEOUT_MS) { waiter.await() }
        delay(FrostProtocol.WRITE_DELAY_MS)
    }

    override suspend fun readStatus(): String = opLock.withLock {
        val c = requireChar()
        delay(FrostProtocol.STATUS_DELAY_MS)
        val waiter = CompletableDeferred<ByteArray>().also { readWaiter = it }
        if (gatt?.readCharacteristic(c) != true) throw FrostBleException(DeviceMessages.NO_ANSWER)
        val bytes = try { withTimeout(READ_TIMEOUT_MS) { waiter.await() } }
        catch (e: TimeoutCancellationException) { throw FrostBleException(DeviceMessages.NO_ANSWER, e) }
        String(bytes, Charsets.UTF_8).trim()
    }

    /**
     * Bonds with the device ("Just Works": no code, Android may show a request to accept). Aura asks for this itself
     * when it refuses a command, so bonding may already be under way; then only wait for it.
     */
    override suspend fun pair(): Boolean {
        val device = target ?: return false
        if (device.bondState == BluetoothDevice.BOND_BONDED) return true   // Android turns encryption on by itself
        if (device.bondState == BluetoothDevice.BOND_NONE) device.createBond()
        return withTimeoutOrNull(PAIR_TIMEOUT_MS) {
            var bonding = false
            var idle = 0
            while (true) {
                delay(PAIR_POLL_MS)
                if (!connected) throw FrostBleException("Aura disconnected while pairing. Connect again and accept the pairing request.")
                when (device.bondState) {
                    BluetoothDevice.BOND_BONDED -> return@withTimeoutOrNull true
                    BluetoothDevice.BOND_BONDING -> bonding = true
                    // refused by the user, or it never started
                    else -> if (bonding || ++idle > PAIR_START_POLLS) return@withTimeoutOrNull false
                }
            }
            @Suppress("UNREACHABLE_CODE") false
        } ?: false
    }

    private fun requireChar(): BluetoothGattCharacteristic {
        if (!connected) throw FrostBleException(DeviceMessages.NOT_CONNECTED)
        return characteristic ?: throw FrostBleException(DeviceMessages.NOT_CONNECTED)
    }

    fun close() {
        closedByUs = true
        connected = false; characteristic = null
        gatt?.let { runCatching { it.disconnect() }; runCatching { it.close() } }
        gatt = null
    }

    companion object {
        const val REQUESTED_MTU = 247
        const val CONNECT_TIMEOUT_MS = 20_000L
        const val READ_TIMEOUT_MS = 5_000L
        const val WRITE_CALLBACK_TIMEOUT_MS = 1_500L
        const val PAIR_TIMEOUT_MS = 45_000L
        const val PAIR_POLL_MS = 250L
        const val PAIR_START_POLLS = 20
    }
}

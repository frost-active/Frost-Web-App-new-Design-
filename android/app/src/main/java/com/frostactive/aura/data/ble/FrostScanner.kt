package com.frostactive.aura.data.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import com.frostactive.aura.domain.ble.FrostProtocol
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

data class FoundDevice(
    val address: String,
    val name: String?,
    val rssi: Int,
    /** name starts with FROST / ESP32_RTC (same filter as frost.py) */
    val looksLikeFrost: Boolean,
    val device: BluetoothDevice,
)

class BleUnavailableException(message: String) : Exception(message)

/** BLE discovery. Emits the growing, de-duplicated list of devices until [timeoutMs] elapses (frost.py: 8 s). */
@Singleton
class FrostScanner @Inject constructor(@ApplicationContext private val context: Context) {

    @SuppressLint("MissingPermission")
    fun scan(timeoutMs: Long = FrostProtocol.SCAN_TIMEOUT_MS): Flow<List<FoundDevice>> = callbackFlow {
        if (!BlePermissions.isBluetoothSupported(context)) throw BleUnavailableException("This device does not support Bluetooth.")
        if (!BlePermissions.hasAll(context)) throw BleUnavailableException("Bluetooth permission is required to find your FROST device.")
        if (!BlePermissions.isBluetoothEnabled(context)) throw BleUnavailableException("Turn Bluetooth on to find your FROST device.")
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        val scanner = adapter.bluetoothLeScanner ?: throw BleUnavailableException("Bluetooth scanner is not available right now.")

        val found = LinkedHashMap<String, FoundDevice>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = try { result.scanRecord?.deviceName ?: result.device.name } catch (_: SecurityException) { null }
                val trimmed = name?.trim()
                found[result.device.address] = FoundDevice(
                    address = result.device.address, name = trimmed, rssi = result.rssi,
                    looksLikeFrost = FrostProtocol.DEVICE_NAME_PREFIXES.any { trimmed?.uppercase()?.startsWith(it.uppercase()) == true },
                    device = result.device,
                )
                trySend(found.values.sortedWith(compareByDescending<FoundDevice> { it.looksLikeFrost }.thenByDescending { it.rssi }))
            }

            override fun onScanFailed(errorCode: Int) { close(BleUnavailableException("Scan failed (code $errorCode). Try again.")) }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, callback)
        val timer = launch { delay(timeoutMs); close() }
        awaitClose {
            timer.cancel()
            try { scanner.stopScan(callback) } catch (_: Exception) { /* adapter turned off */ }
        }
    }

    /** Resolve a previously used device by address without scanning (used for reconnects). */
    @SuppressLint("MissingPermission")
    fun deviceFor(address: String): BluetoothDevice? {
        if (!BlePermissions.isBluetoothSupported(context) || !BluetoothManagerCompat.validAddress(address)) return null
        return (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter.getRemoteDevice(address)
    }
}

private object BluetoothManagerCompat {
    fun validAddress(address: String) = android.bluetooth.BluetoothAdapter.checkBluetoothAddress(address)
}

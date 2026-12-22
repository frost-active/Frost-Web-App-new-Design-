package com.frostactive.aura.data.ble

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.frostactive.aura.core.ApplicationScope
import com.frostactive.aura.data.local.SettingsStore
import com.frostactive.aura.domain.ble.DeviceMessages
import com.frostactive.aura.domain.ble.FrostProtocol
import com.frostactive.aura.domain.ble.FrostSession
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ConnectionState {
    data object Idle : ConnectionState
    data class Connecting(val name: String?) : ConnectionState
    data class Handshaking(val name: String?) : ConnectionState
    data class Ready(val device: ConnectedDevice) : ConnectionState
    /** Link dropped unexpectedly; [attempt] reconnects so far, next one in [retryInMs]. */
    data class Recovering(val name: String?, val attempt: Int, val retryInMs: Long) : ConnectionState
    data class Failed(val message: String) : ConnectionState
}

data class ConnectedDevice(
    val address: String,
    val name: String?,
    /** Device MAC as reported by `MAC:GET` (identifies the binding / Firestore documents). */
    val mac: String?,
    val firmwareVersion: String?,
    val otaBusy: Boolean,
    val mtu: Int,
    /** What the user has to do on Aura ("Aura needs attention. …"), null when all is well. */
    val attention: String? = null,
)

sealed interface DeviceEvent {
    data class Connected(val device: ConnectedDevice) : DeviceEvent
    data class Disconnected(val unexpected: Boolean) : DeviceEvent
    data class TimeSyncFailed(val reason: String) : DeviceEvent
}

/**
 * Owns the single BLE session. Handshake on connect (web-app order): `MAC:GET` → `SET <time>` → `OTA:INFO` → `ERRORS:GET`.
 * Setting the time is the first change, so that is where a new phone gets paired.
 * Unexpected drops are recovered with exponential back-off until the user disconnects explicitly.
 */
@Singleton
class FrostDeviceManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val scanner: FrostScanner,
    private val settings: SettingsStore,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    val device: StateFlow<ConnectedDevice?> = _state.map { (it as? ConnectionState.Ready)?.device }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val _events = MutableSharedFlow<DeviceEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<DeviceEvent> = _events.asSharedFlow()

    private var client: FrostGattClient? = null
    private var session: FrostSession? = null
    private val sessionLock = Mutex()
    private val connectLock = Mutex()
    private var recoveryJob: Job? = null
    private var wantsConnection = false
    private var target: Pair<String, String?>? = null

    val isReady: Boolean get() = _state.value is ConnectionState.Ready

    /** User-initiated connect. Starts the foreground service so the link survives backgrounding. */
    @SuppressLint("MissingPermission")
    suspend fun connect(address: String, name: String?): Result<ConnectedDevice> = connectLock.withLock {
        recoveryJob?.cancel()
        wantsConnection = true
        target = address to name
        // Publish the state first so the service does not see `Idle` and stop itself.
        _state.value = ConnectionState.Connecting(name)
        startService()
        val result = attempt(address, name)
        if (result.isFailure) { wantsConnection = false; stopService() }
        result
    }

    private suspend fun attempt(address: String, name: String?): Result<ConnectedDevice> {
        val bt = scanner.deviceFor(address) ?: return fail("Bluetooth is unavailable or the saved device address is invalid.")
        client?.close(); client = null; session = null
        _state.value = ConnectionState.Connecting(name)
        val c = FrostGattClient(context) { unexpected, _ -> if (unexpected) onUnexpectedDrop() }
        return try {
            c.connect(bt)
            client = c
            _state.value = ConnectionState.Handshaking(name)
            val s = FrostSession(c)
            session = s
            val device = handshake(s, c, address, name)
            _state.value = ConnectionState.Ready(device)
            settings.saveLastDevice(address, device.name, device.mac)
            _events.tryEmit(DeviceEvent.Connected(device))
            Result.success(device)
        } catch (e: CancellationException) {
            c.close(); throw e
        } catch (e: Exception) {
            c.close(); client = null; session = null
            fail(e.message ?: "Connection failed")
        }
    }

    private suspend fun handshake(s: FrostSession, c: FrostGattClient, address: String, name: String?): ConnectedDevice {
        val mac = s.readMac()
        try { s.syncTime() } catch (e: Exception) { _events.tryEmit(DeviceEvent.TimeSyncFailed(e.message ?: "Aura's clock couldn't be set. Reconnect to try again.")) }
        val ota = try { FrostProtocol.parseOtaInfo(s.otaInfo()) } catch (_: Exception) { FrostProtocol.OtaInfo(null, false) }
        val attention = try { s.readAttention() } catch (_: Exception) { null }
        return ConnectedDevice(address, name, mac, ota.version, ota.busy, c.mtu, attention)
    }

    private fun fail(message: String): Result<ConnectedDevice> {
        _state.value = ConnectionState.Failed(message)
        if (!wantsConnection) stopService()
        return Result.failure(FrostBleException(message))
    }

    /** User-initiated disconnect: stops recovery and the foreground service. */
    fun disconnect() {
        wantsConnection = false
        recoveryJob?.cancel()
        client?.close(); client = null; session = null
        val was = _state.value is ConnectionState.Ready
        _state.value = ConnectionState.Idle
        if (was) _events.tryEmit(DeviceEvent.Disconnected(unexpected = false))
        stopService()
    }

    private fun onUnexpectedDrop() {
        if (!wantsConnection) return
        client = null; session = null
        _events.tryEmit(DeviceEvent.Disconnected(unexpected = true))
        val (address, name) = target ?: return
        recoveryJob?.cancel()
        recoveryJob = scope.launch {
            val auto = settings.settings.first().autoReconnect
            if (!auto) { _state.value = ConnectionState.Failed("Aura disconnected."); return@launch }
            var attempt = 0
            while (isActive && wantsConnection && attempt < MAX_RECOVERY_ATTEMPTS) {
                attempt++
                val wait = minOf(BACKOFF_BASE_MS shl (attempt - 1).coerceAtMost(5), BACKOFF_MAX_MS)
                _state.value = ConnectionState.Recovering(name, attempt, wait)
                delay(wait)
                if (!wantsConnection) return@launch
                val result = connectLock.withLock { attempt(address, name) }
                if (result.isSuccess) return@launch
            }
            if (wantsConnection) { _state.value = ConnectionState.Failed("Could not reconnect to your FROST device."); stopService(); wantsConnection = false }
        }
    }

    /**
     * Runs [block] with exclusive access to the device session. Operations are serialised (one at a time), exactly
     * like the web app's single in-flight sync.
     */
    suspend fun <T> withSession(block: suspend (FrostSession) -> T): T = sessionLock.withLock {
        val s = session
        if (s == null || !s.isConnected) throw FrostBleException(DeviceMessages.NOT_CONNECTED)
        block(s)
    }

    private fun startService() {
        ContextCompat.startForegroundService(context, Intent(context, FrostConnectionService::class.java))
    }

    private fun stopService() { context.stopService(Intent(context, FrostConnectionService::class.java)) }

    companion object {
        const val MAX_RECOVERY_ATTEMPTS = 12
        const val BACKOFF_BASE_MS = 2_000L
        const val BACKOFF_MAX_MS = 60_000L
    }
}

package com.frostactive.aura.feature.device

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.frostactive.aura.data.ble.*
import com.frostactive.aura.data.local.SettingsStore
import com.frostactive.aura.data.model.BindingState
import com.frostactive.aura.data.model.DeviceDoc
import com.frostactive.aura.data.repo.*
import com.frostactive.aura.domain.ble.DeviceMessages
import com.frostactive.aura.domain.ble.FrostProtocol
import com.frostactive.aura.domain.ble.FrostSession
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ScanState(val scanning: Boolean = false, val devices: List<FoundDevice> = emptyList(), val error: String? = null, val showAll: Boolean = false) {
    val visible: List<FoundDevice> get() = if (showAll || devices.none { it.looksLikeFrost }) devices else devices.filter { it.looksLikeFrost }
}

/** Result of a read-only device query, shown in a sheet (frost.py's "ESP32 -> PC: …" lines). */
data class DeviceReply(val title: String, val lines: List<String>)

@HiltViewModel
class DeviceViewModel @Inject constructor(
    private val manager: FrostDeviceManager,
    private val scanner: FrostScanner,
    private val hub: AppDataHub,
    private val devices: DeviceRepository,
    private val firmware: FirmwareRepository,
    private val settings: SettingsStore,
    private val tasks: DeviceTaskCenter,
) : ViewModel() {

    val connection: StateFlow<ConnectionState> = manager.state
    val device: StateFlow<ConnectedDevice?> = manager.device
    val binding: StateFlow<BindingState> = hub.bindingState
    val deviceDoc: StateFlow<DeviceDoc> = hub.deviceDoc
    val lastDevice = settings.lastDevice.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val user = hub.user

    private val _scan = MutableStateFlow(ScanState())
    val scan: StateFlow<ScanState> = _scan.asStateFlow()

    private val _busy = MutableStateFlow<String?>(null)
    /** Label of the operation in progress (null when idle). */
    val busy: StateFlow<String?> = _busy.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _reply = MutableStateFlow<DeviceReply?>(null)
    val reply: StateFlow<DeviceReply?> = _reply.asStateFlow()

    /** The bottle setup step Aura is waiting for; null when no setup is running. */
    val bottleStep: StateFlow<String?> = tasks.bottleStep
    val sounds: StateFlow<SoundsUi> = tasks.sounds

    private var scanJob: Job? = null

    init {
        viewModelScope.launch { tasks.messages.collect { _messages.tryEmit(it) } }
        viewModelScope.launch {
            manager.events.collect { e ->
                when (e) {
                    is DeviceEvent.TimeSyncFailed -> _messages.tryEmit(e.reason)
                    is DeviceEvent.Disconnected -> if (e.unexpected) _messages.tryEmit("Aura disconnected")
                    is DeviceEvent.Connected -> _messages.tryEmit(DeviceMessages.CONNECTED)
                }
            }
        }
    }

    // ---- scan / connect -------------------------------------------------------------------------------

    fun startScan() {
        scanJob?.cancel()
        _scan.update { it.copy(scanning = true, error = null, devices = emptyList()) }
        scanJob = viewModelScope.launch {
            scanner.scan().catch { e -> _scan.update { it.copy(error = e.message ?: "Scan failed", scanning = false) } }
                .onCompletion { _scan.update { it.copy(scanning = false) } }
                .collect { list -> _scan.update { it.copy(devices = list) } }
        }
    }

    fun stopScan() { scanJob?.cancel(); _scan.update { it.copy(scanning = false) } }
    fun setShowAll(v: Boolean) = _scan.update { it.copy(showAll = v) }

    fun connect(found: FoundDevice, onDone: (Boolean) -> Unit = {}) = connect(found.address, found.name, onDone)

    fun connect(address: String, name: String?, onDone: (Boolean) -> Unit = {}) {
        stopScan()
        viewModelScope.launch {
            val r = manager.connect(address, name)
            r.onFailure { _messages.tryEmit(it.message ?: "Connection failed") }
            onDone(r.isSuccess)
        }
    }

    fun reconnectLast() { lastDevice.value?.let { connect(it.address, it.name) } }
    fun disconnect() = manager.disconnect()

    // ---- binding ------------------------------------------------------------------------------------

    fun bind() = run("Binding device…") {
        hub.bindConnectedDevice().onSuccess { _messages.tryEmit("Aura is linked to your account") }.onFailure { _messages.tryEmit(it.message ?: "Aura couldn't be linked. Try again.") }
    }

    // ---- device operations -----------------------------------------------------------------------------

    private fun run(label: String, block: suspend () -> Unit) {
        if (_busy.value != null) return
        viewModelScope.launch {
            _busy.value = label
            try { block() } catch (e: Exception) { _messages.tryEmit(e.message ?: "Aura couldn't do that. Try again.") } finally { _busy.value = null }
        }
    }

    private suspend fun requireOwned(): Pair<String, String> {
        val uid = hub.user.value?.uid ?: throw IllegalStateException("Sign in first.")
        val mac = manager.device.value?.mac ?: throw IllegalStateException("Connect your FROST device first.")
        val own = devices.ensureOwnership(mac, uid)
        if (!own.allowed) throw IllegalStateException(own.message)
        return uid to mac
    }

    /** Fire-and-confirm command (web `runQuickCommand`). */
    private fun quick(label: String, command: String, success: String, after: suspend () -> Unit = {}) = run(label) {
        manager.withSession { it.command(command) }
        after(); _messages.tryEmit(success)
    }

    /** Read-only query shown in the reply sheet. */
    fun query(title: String, vararg commands: String) = run(title) {
        val lines = manager.withSession { s -> commands.map { c -> c to s.command(c) } }
        _reply.value = DeviceReply(title, lines.map { (_, r) -> DeviceMessages.describe(r) }.distinct())
    }

    fun dismissReply() { _reply.value = null }

    fun setVolume(v: Int) = quick("Setting volume…", FrostProtocol.setVolume(v), if (v == 0) "Volume set to 0. Device is muted." else "Volume set to $v")

    fun setDnd(enabled: Boolean) = run("Updating Do Not Disturb…") {
        manager.withSession { it.command(if (enabled) FrostProtocol.DND_ON else FrostProtocol.DND_OFF) }
        val (uid, mac) = requireOwned()
        runCatching { devices.saveDnd(uid, mac, enabled) }.onFailure { _messages.tryEmit("DND status could not be saved to the cloud") }
        _messages.tryEmit(if (enabled) "Do Not Disturb enabled" else "Do Not Disturb disabled")
    }

    fun saveWifi(ssid: String, password: String) = run("Saving Wi-Fi…") {
        val cmd = try { FrostProtocol.wifiSet(ssid, password) } catch (e: IllegalArgumentException) { _messages.tryEmit(e.message ?: "Invalid Wi-Fi details"); return@run }
        manager.withSession { it.command(cmd) }
        _messages.tryEmit("Wi-Fi details saved on Aura")
    }

    fun wifiStatus() = query("Wi-Fi status", FrostProtocol.WIFI_STATUS)

    fun rename(name: String) = run("Renaming…") {
        FrostProtocol.validateDeviceName(name)?.let { _messages.tryEmit(it); return@run }
        val (uid, mac) = requireOwned()
        manager.withSession { it.command(FrostProtocol.DEVICE_NAME_SET_PREFIX + name.trim()) }
        devices.saveDeviceName(uid, mac, name.trim()).onSuccess { _messages.tryEmit("Device renamed to ${name.trim()}") }.onFailure { _messages.tryEmit(it.message ?: "Rename failed") }
    }

    // OTA (frost.py 24-28)
    fun refreshFirmware() = run("Checking firmware…") {
        val (uid, mac) = requireOwned()
        val s = firmware.refresh(uid, mac)
        _messages.tryEmit(if (s.updateAvailable) "Firmware update available" else "Firmware is up to date")
    }
    fun otaInfo() = query("Firmware information", FrostProtocol.OTA_INFO)
    fun otaCheck() = query("Check for update", FrostProtocol.OTA_CHECK)
    fun otaStatus() = query("Update status", FrostProtocol.OTA_STATUS)
    fun otaStart() = quick("Starting update…", FrostProtocol.OTA_START, "Update started. Keep Aura plugged in.")
    fun otaCancel() = query("Cancel update", FrostProtocol.OTA_CANCEL)

    // Bottle (web: BOTTLE:LEARN_* then bottle flags in the device doc)
    fun calibrateBottle() {
        viewModelScope.launch {
            try { val (uid, mac) = requireOwned(); tasks.setUpBottle(uid, mac) }
            catch (e: Exception) { _messages.tryEmit(e.message ?: "Bottle setup couldn't start. Try again.") }
        }
    }
    fun cancelBottle() = tasks.cancelBottle()

    // Sounds (AUDIO:UPLOAD_*; the files go to the page Aura serves on its own Wi-Fi)
    fun addSounds() = tasks.addSounds()
    fun finishSounds() = tasks.finishSounds()

    fun setLearning(enabled: Boolean) = run("Updating water learning…") {
        val (uid, mac) = requireOwned()
        manager.withSession { it.command(if (enabled) FrostProtocol.BOTTLE_LEARN_START else FrostProtocol.BOTTLE_LEARN_CANCEL) }
        devices.saveBottle(uid, mac, calibrated = null, learning = enabled)
        _messages.tryEmit("Water tracking ${if (enabled) "turned on" else "turned off"}")
    }
    fun bottleStatus() = query("Bottle calibration", FrostProtocol.BOTTLE_STATUS)
    fun consumptionStatus() = query("Consumption tracking", FrostProtocol.CONSUMPTION_STATUS)
    fun setTracking(enabled: Boolean) = quick("Updating tracking…", if (enabled) FrostProtocol.CONSUMPTION_ENABLE else FrostProtocol.CONSUMPTION_DISABLE,
        if (enabled) "Water tracking turned on" else "Water tracking turned off")
    fun resetDailyConsumption() = quick("Resetting…", FrostProtocol.CONSUMPTION_RESET, "Daily consumption reset")
    fun setDeviceGoal(ml: Int) = run("Setting goal…") {
        val cmd = try { FrostProtocol.setConsumptionGoal(ml) } catch (e: IllegalArgumentException) { _messages.tryEmit(e.message ?: "Invalid goal"); return@run }
        manager.withSession { it.command(cmd) }
        _messages.tryEmit("Daily goal set to $ml ml")
    }

    // Time + statistics + advanced
    fun syncTime() = run("Syncing time…") { manager.withSession { it.syncTime() }; _messages.tryEmit("Aura's clock is set") }
    fun deviceInfo() = query("Device information", FrostProtocol.DEVICE_GET, FrostProtocol.DEVICE_NAME_GET, FrostProtocol.MAC_GET)
    fun resetTodayStats() = quick("Resetting statistics…", FrostProtocol.STATS_RESET, "Today's statistics were reset")
    fun clearStatsHistory() = quick("Clearing history…", FrostProtocol.STATS_HISTORY_CLEAR, "Statistics history cleared")
    fun syncStatistics(history: Boolean) = run(if (history) "Reading history…" else "Reading today's statistics…") {
        val ok = hub.syncStatistics(if (history) FrostSession.StatsMode.HISTORY else FrostSession.StatsMode.TODAY)
        _messages.tryEmit(if (ok) "Statistics synchronized" else hub.statsError.value ?: "Statistics could not be read")
    }
    fun statsForDate(yyyymmdd: String) = run("Reading $yyyymmdd…") {
        val days = manager.withSession { it.readStatisticsForDate(yyyymmdd) }
        _reply.value = DeviceReply("Statistics $yyyymmdd", if (days.isEmpty()) listOf("No data for that date.") else days.map { d ->
            "Hydration ${d.hydMl} ml · ack ${d.hydAck}/miss ${d.hydMiss}\nStretch ${d.strAck}/${d.strMiss} · Eye ${d.eyeAck}/${d.eyeMiss} · Walk ${d.walkAck}/${d.walkMiss}\nMeditation ${d.meditAck}/${d.meditMiss} · Medication ${d.medAck}/${d.medMiss} · Custom ${d.custAck}/${d.custMiss}"
        })
    }
    fun rawCommand(command: String) = run("Sending…") {
        val c = command.trim(); if (c.isEmpty()) { _messages.tryEmit("No command entered."); return@run }
        val r = manager.withSession { it.command(c) }
        _reply.value = DeviceReply("Device reply", listOf("$c\n$r"))
    }
    fun readRaw() = run("Reading…") {
        val r = manager.withSession { it.readRaw() }
        _reply.value = DeviceReply("Raw status", listOf(r))
    }
}

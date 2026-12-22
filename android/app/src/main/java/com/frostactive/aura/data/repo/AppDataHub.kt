package com.frostactive.aura.data.repo

import com.frostactive.aura.core.ApplicationScope
import com.frostactive.aura.data.ble.ConnectedDevice
import com.frostactive.aura.data.ble.DeviceEvent
import com.frostactive.aura.data.ble.FrostDeviceManager
import com.frostactive.aura.data.model.*
import com.frostactive.aura.domain.ble.FrostSession
import com.frostactive.aura.domain.challenge.Challenge
import com.frostactive.aura.domain.schedule.*
import com.frostactive.aura.domain.stats.DayStats
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

sealed interface SavedState {
    data object NoDevice : SavedState
    data object Loading : SavedState
    /** Signed in and bound, but nothing has ever been synced. */
    data object Empty : SavedState
    data class Ready(val model: SyncedModel, val lastSyncedAt: Long?) : SavedState
    data class Error(val message: String) : SavedState
}

sealed interface SyncUiState {
    data object Idle : SyncUiState
    data class Running(val step: String) : SyncUiState
    data class Done(val result: SyncResult) : SyncUiState
    data class Failed(val message: String) : SyncUiState
}

/**
 * The single source of truth for everything signed-in screens show: who is signed in, which device is "active",
 * the last-synced schedule, the editable draft, cached statistics and live challenge data.
 */
@Singleton
class AppDataHub @Inject constructor(
    private val auth: AuthRepository,
    private val devices: DeviceRepository,
    private val schedules: ScheduleRepository,
    private val statistics: StatisticsRepository,
    private val challengeRepo: ChallengeRepository,
    private val manager: FrostDeviceManager,
    @ApplicationScope private val scope: CoroutineScope,
) {
    val user: StateFlow<AuthUser?> = auth.user.stateIn(scope, SharingStarted.Eagerly, auth.current)

    private val boundMac = MutableStateFlow<String?>(null)
    /** MAC the app is showing data for: the account's bound device, else whatever is connected. */
    val activeMac: StateFlow<String?> = combine(boundMac, manager.device) { bound, dev -> bound ?: dev?.mac }
        .stateIn(scope, SharingStarted.Eagerly, null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val bindingState: StateFlow<BindingState> = combine(user, manager.device.map { it?.mac }.distinctUntilChanged()) { u, mac -> u to mac }
        .flatMapLatest { (u, mac) ->
            if (u == null || mac == null) flowOf(BindingState.Unknown)
            else devices.observeBinding(mac).map { b ->
                when { b == null -> BindingState.Unbound; b.boundUid == u.uid -> BindingState.Owned(b); else -> BindingState.OtherAccount(b) }
            }.catch { emit(BindingState.Unknown) }
        }.stateIn(scope, SharingStarted.Eagerly, BindingState.Unknown)

    @OptIn(ExperimentalCoroutinesApi::class)
    val deviceDoc: StateFlow<DeviceDoc> = combine(user, activeMac) { u, m -> u to m }.flatMapLatest { (u, m) ->
        if (u == null || m == null) flowOf(DeviceDoc()) else devices.observeDevice(u.uid, m).catch { emit(DeviceDoc()) }
    }.stateIn(scope, SharingStarted.Eagerly, DeviceDoc())

    @OptIn(ExperimentalCoroutinesApi::class)
    val saved: StateFlow<SavedState> = combine(user, activeMac) { u, m -> u to m }.flatMapLatest { (u, m) ->
        if (u == null || m == null) flowOf(SavedState.NoDevice)
        else schedules.observeSaved(u.uid, m).map<SavedConfig?, SavedState> { sc ->
            if (sc == null) SavedState.Empty
            else try { SavedState.Ready(SyncedConfigParser.parse(sc.config), sc.lastSyncedAtMillis) }
            catch (e: UnsupportedConfigException) { SavedState.Error(e.message ?: "Unreadable schedule") }
        }.onStart { emit(SavedState.Loading) }.catch { emit(SavedState.Error(it.message ?: "Unable to load the saved schedule.")) }
    }.stateIn(scope, SharingStarted.Eagerly, SavedState.NoDevice)

    @OptIn(ExperimentalCoroutinesApi::class)
    val stats: StateFlow<List<DayStats>> = activeMac.flatMapLatest { m -> if (m == null) flowOf(emptyList()) else statistics.observe(m) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val challenges: StateFlow<List<Challenge>> = user.flatMapLatest { u ->
        if (u == null) flowOf(emptyList()) else challengeRepo.observeMine(u.uid).catch { emit(emptyList()) }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val notifications: StateFlow<List<ChallengeNotification>> = user.flatMapLatest { u ->
        if (u == null) flowOf(emptyList()) else challengeRepo.observeNotifications(u.uid).catch { emit(emptyList()) }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    // ---- editable draft -------------------------------------------------------------------------------

    private val _draft = MutableStateFlow(DeviceSchedule.factoryDefault().copy(habitIds = emptySet()))
    val draft: StateFlow<DeviceSchedule> = _draft.asStateFlow()
    private var adoptedSignature: String? = null

    /** True while the draft differs from the last synced schedule (the web's "unsynced edits" dot). */
    val dirty: StateFlow<Boolean> = combine(_draft, saved) { d, s -> isDirty(d, s) }.stateIn(scope, SharingStarted.Eagerly, false)

    private fun isDirty(d: DeviceSchedule, s: SavedState): Boolean {
        val today = LocalDate.now()
        return when (s) {
            is SavedState.Ready -> stableStringify(DeviceJsonBuilder.build(d, today, true)) != stableStringify(DeviceJsonBuilder.build(s.model.schedule, today, true))
            SavedState.Empty -> d.habitIds.isNotEmpty()
            else -> false
        }
    }

    fun edit(transform: (DeviceSchedule) -> DeviceSchedule) { _draft.update(transform) }

    /** Discards unsynced edits ("Undo"). */
    fun undoEdits() {
        when (val s = saved.value) {
            is SavedState.Ready -> _draft.value = withStoredGoal(s.model.schedule)
            SavedState.Empty -> _draft.value = DeviceSchedule.factoryDefault().copy(habitIds = emptySet())
            else -> Unit
        }
    }

    private fun withStoredGoal(s: DeviceSchedule): DeviceSchedule {
        val goal = deviceDoc.value.dailyGoalMl
        return if (goal != null && goal > 0) s.copy(goalMl = goal.coerceIn(0, 6000)) else s
    }

    // ---- sync ----------------------------------------------------------------------------------------

    private val _sync = MutableStateFlow<SyncUiState>(SyncUiState.Idle)
    val syncState: StateFlow<SyncUiState> = _sync.asStateFlow()
    private val syncMutex = kotlinx.coroutines.sync.Mutex()

    suspend fun syncSchedule(): SyncUiState {
        if (!syncMutex.tryLock()) return _sync.value
        try {
            val u = user.value ?: return SyncUiState.Failed("Sign in to your account before syncing this device.").also { _sync.value = it }
            val dev = manager.device.value ?: return SyncUiState.Failed("Connect your FROST Aura device to sync the schedule.").also { _sync.value = it }
            val mac = dev.mac ?: return SyncUiState.Failed("The device did not report its address. Reconnect and try again.").also { _sync.value = it }
            _sync.value = SyncUiState.Running("Starting…")
            val result = try {
                val r = schedules.syncToDevice(
                    _draft.value, mac, u.uid, u.email.orEmpty(), LocalDate.now(), devices,
                    session = { block -> manager.withSession { block(it) } },
                    onProgress = { step -> _sync.value = SyncUiState.Running(step) },
                )
                if (r == SyncResult.Synced) runCatching { devices.saveDailyGoal(u.uid, mac, _draft.value.goalMl) }
                SyncUiState.Done(r)
            } catch (e: SyncValidationException) { SyncUiState.Failed(e.message ?: "Cannot sync.")
            } catch (e: ScheduleRepository.SyncRefused) { SyncUiState.Failed(e.message ?: "Cannot sync.")
            } catch (e: Exception) { SyncUiState.Failed(e.message ?: "Your habits couldn't be sent to Aura. Try again.") }
            _sync.value = result
            return result
        } finally { syncMutex.unlock() }
    }

    fun clearSyncState() { _sync.value = SyncUiState.Idle }

    // ---- statistics -----------------------------------------------------------------------------------

    private val _statsBusy = MutableStateFlow(false)
    val statsBusy: StateFlow<Boolean> = _statsBusy.asStateFlow()
    private val _statsError = MutableStateFlow<String?>(null)
    val statsError: StateFlow<String?> = _statsError.asStateFlow()

    suspend fun syncStatistics(mode: FrostSession.StatsMode = FrostSession.StatsMode.TODAY): Boolean {
        val u = user.value ?: return false
        val mac = manager.device.value?.mac ?: return false
        if (_statsBusy.value) return false
        _statsBusy.value = true; _statsError.value = null
        return try { statistics.syncFromDevice(mode, mac, u.uid); true }
        catch (e: Exception) { _statsError.value = e.message ?: "Statistics could not be read."; false }
        finally { _statsBusy.value = false }
    }

    suspend fun refreshBoundMac() {
        val u = user.value ?: run { boundMac.value = null; return }
        boundMac.value = runCatching { devices.latestBindingFor(u.uid)?.macAddress }.getOrNull() ?: boundMac.value
    }

    init {
        // adopt the cloud copy into the editable draft whenever it changes (web: restoreSyncedConfiguration)
        scope.launch {
            saved.collect { s ->
                when (s) {
                    is SavedState.Ready -> {
                        val sig = stableStringify(DeviceJsonBuilder.build(s.model.schedule, LocalDate.now(), true))
                        if (sig != adoptedSignature) { adoptedSignature = sig; _draft.value = withStoredGoal(s.model.schedule) }
                    }
                    SavedState.Empty -> if (adoptedSignature != EMPTY) {
                        // Habits chosen before Aura was connected (first use) stay; another device's schedule does not.
                        val chosenBeforeConnecting = adoptedSignature == null && _draft.value.habitIds.isNotEmpty()
                        adoptedSignature = EMPTY
                        if (!chosenBeforeConnecting) _draft.value = DeviceSchedule.factoryDefault().copy(habitIds = emptySet())
                    }
                    SavedState.NoDevice -> adoptedSignature = null
                    else -> Unit
                }
            }
        }
        scope.launch {
            var lastUid: String? = null
            user.collect { u ->
                // a draft belongs to one account
                if (lastUid != null && u?.uid != lastUid) _draft.value = DeviceSchedule.factoryDefault().copy(habitIds = emptySet())
                lastUid = u?.uid
                refreshBoundMac()
            }
        }
        // keep the Room cache in step with Firestore for the active device
        scope.launch {
            activeMac.collectLatest { mac -> if (mac != null && user.value != null) runCatching { statistics.mirrorRemote(mac) } }
        }
        scope.launch {
            manager.events.collect { e ->
                if (e is DeviceEvent.Connected) {
                    // the device's own MAC may be bound to this account already, or the user may bind it next
                    delay(300); refreshBoundMac()
                    if (withTimeoutOrNull(4000) { bindingState.first { it !is BindingState.Unknown } } is BindingState.Owned) syncStatistics()
                }
            }
        }
    }

    suspend fun bindConnectedDevice(): Result<Unit> {
        val u = user.value ?: return Result.failure(Exception("Sign in first."))
        val dev = manager.device.value ?: return Result.failure(Exception("Connect your FROST device first."))
        val mac = dev.mac ?: return Result.failure(Exception("The device did not report its address."))
        val email = u.email ?: return Result.failure(Exception("Your account has no email address."))
        val r = devices.bind(mac, u.uid, email)
        if (r.isSuccess) {
            refreshBoundMac()
            // tell the firmware the binding is confirmed (web app: `BIND:OK`)
            runCatching { manager.withSession { it.command(com.frostactive.aura.domain.ble.FrostProtocol.BIND_OK) } }
        }
        return r
    }

    private companion object { const val EMPTY = "<empty>" }
}

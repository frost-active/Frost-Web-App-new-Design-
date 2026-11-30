package com.frostactive.aura.feature.challenges

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.frostactive.aura.data.ble.FrostDeviceManager
import com.frostactive.aura.data.model.BindingState
import com.frostactive.aura.data.repo.AppDataHub
import com.frostactive.aura.data.repo.ChallengeNotification
import com.frostactive.aura.data.repo.ChallengeRepository
import com.frostactive.aura.domain.challenge.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ChallengeItem(val challenge: Challenge, val me: Participant?) {
    val isInvite: Boolean get() = me?.status == ParticipantStatus.INVITED && challenge.status == ChallengeStatus.PENDING
}

data class ChallengesUiState(
    val loading: Boolean = true,
    val items: List<ChallengeItem> = emptyList(),
    val notifications: List<ChallengeNotification> = emptyList(),
    val deviceReady: Boolean = false,
    val busyId: String? = null,
    val uid: String = "",
) {
    val invites get() = items.filter { it.isInvite }
    val active get() = items.filter { it.challenge.status == ChallengeStatus.ACTIVE || (it.challenge.status == ChallengeStatus.PENDING && !it.isInvite) }
    val finished get() = items.filter { it.challenge.status == ChallengeStatus.COMPLETED || it.challenge.status == ChallengeStatus.CANCELLED }
}

@HiltViewModel
class ChallengesViewModel @Inject constructor(
    private val hub: AppDataHub, private val repo: ChallengeRepository, private val manager: FrostDeviceManager,
) : ViewModel() {

    @OptIn(ExperimentalCoroutinesApi::class)
    private val items: Flow<List<ChallengeItem>> = combine(hub.challenges, hub.user) { c, u -> c to u }.flatMapLatest { (list, u) ->
        if (u == null || list.isEmpty()) flowOf(emptyList())
        else combine(list.map { ch -> repo.observeParticipant(ch.id, u.uid).map { p -> ChallengeItem(ch, p) } }) { it.toList() }
    }

    val state: StateFlow<ChallengesUiState> = combine(items, hub.notifications, hub.bindingState, manager.device, hub.user) { it, n, b, d, u ->
        ChallengesUiState(false, it, n, d != null && b is BindingState.Owned, null, u?.uid.orEmpty())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChallengesUiState())

    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun standings(id: String): Flow<List<Standing>> = repo.observeStandings(id)

    fun markRead(n: ChallengeNotification) { val u = hub.user.value ?: return; if (n.unread) viewModelScope.launch { runCatching { repo.markRead(u.uid, n.id) } } }
    fun markAllRead() { state.value.notifications.filter { it.unread }.forEach(::markRead) }

    /** Accept (needs a connected, bound device) or decline; accepting then writes the challenge habit to the device. */
    fun respond(challengeId: String, accept: Boolean) {
        if (_busy.value != null) return
        viewModelScope.launch {
            _busy.value = challengeId
            try {
                if (accept && !state.value.deviceReady) { _messages.tryEmit("Connect and bind your Frost device before accepting."); return@launch }
                val r = repo.respond(challengeId, accept)
                if (!accept) { _messages.tryEmit("Invitation declined"); return@launch }
                val eventId = r.deviceEventId ?: throw IllegalStateException("The accepted challenge has no device event ID.")
                try {
                    val ch = repo.getChallenge(challengeId) ?: throw IllegalStateException("Challenge details could not be loaded.")
                    val json = ChallengeDeviceJson.build(listOf(ChallengeDeviceJson.Input(ch.habit, ch.startDate, ch.endDate, eventId)))
                    manager.withSession { it.sendJsonConfiguration(json) }
                    repo.reportDeviceSync(challengeId, true, eventId)
                    _messages.tryEmit("You're in! The challenge is on your device.")
                } catch (e: Exception) {
                    runCatching { repo.reportDeviceSync(challengeId, false, eventId) }
                    _messages.tryEmit("Accepted, but syncing to your device failed: ${e.message}")
                }
            } catch (e: Exception) { _messages.tryEmit(e.message ?: "Something went wrong") } finally { _busy.value = null }
        }
    }

    /** Retry writing an accepted challenge to the device. */
    fun retryDeviceSync(challengeId: String, eventId: String) {
        viewModelScope.launch {
            try {
                val ch = repo.getChallenge(challengeId) ?: return@launch
                manager.withSession { it.sendJsonConfiguration(ChallengeDeviceJson.build(listOf(ChallengeDeviceJson.Input(ch.habit, ch.startDate, ch.endDate, eventId)))) }
                repo.reportDeviceSync(challengeId, true, eventId); _messages.tryEmit("Challenge synced to your device")
            } catch (e: Exception) { _messages.tryEmit(e.message ?: "Device sync failed") }
        }
    }
}

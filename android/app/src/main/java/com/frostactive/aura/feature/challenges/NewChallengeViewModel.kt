package com.frostactive.aura.feature.challenges

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.frostactive.aura.data.ble.FrostDeviceManager
import com.frostactive.aura.data.model.BindingState
import com.frostactive.aura.data.repo.AppDataHub
import com.frostactive.aura.data.repo.ChallengeRepository
import com.frostactive.aura.data.repo.ChallengeUser
import com.frostactive.aura.data.repo.ScheduleDate
import com.frostactive.aura.domain.challenge.*
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.model.Weekday
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class NewChallengeState(
    val step: Int = 1,
    val name: String = "",
    val label: String = "",
    val times: List<TimeOfDay> = listOf(TimeOfDay(9, 0)),
    val days: Set<Weekday> = Weekday.ALL,
    val displayMin: Int = 1,
    val startDate: String = "",
    val durationDays: Int = 7,
    val includeMe: Boolean = true,
    val query: String = "",
    val results: List<ChallengeUser> = emptyList(),
    val searching: Boolean = false,
    val selected: List<ChallengeUser> = emptyList(),
    val schedule: ScheduleDate? = null,
    val deviceReady: Boolean = false,
    val submitting: Boolean = false,
    val error: String? = null,
    val doneMessage: String? = null,
) {
    val habitDraft get() = ChallengeHabitDraft(label.trim(), times, if (days.size >= 7) emptyList() else Weekday.entries.filter { it in days }.map { it.key }, displayMin * 60_000L)
    val endDate: String? get() = runCatching { ChallengeRules.computeEndDate(startDate, durationDays, habitDraft.days) }.getOrNull()
    val habitError: String? get() = when {
        label.isBlank() -> null
        !ChallengeRules.isChallengeableName(label) -> "Pick your own name — built-in habit names like “Hydration” can't be challenges."
        !ChallengeRules.isValidDraft(habitDraft) -> "Use up to ${ChallengeConstants.MAX_LABEL} characters and 1–${ChallengeConstants.MAX_CUES} times."
        else -> null
    }
    val scheduleError: String? get() = schedule?.let { ChallengeRules.scheduleError(startDate, it.today, times, it.currentMinuteOfDay) }
    val step1Valid get() = label.isNotBlank() && habitError == null && ChallengeRules.isValidDraft(habitDraft) && startDate.isNotEmpty() && scheduleError == null && endDate != null
    val step2Valid get() = ChallengeRules.isValidInviteeCount(selected.size) && (!includeMe || deviceReady)
}

@HiltViewModel
class NewChallengeViewModel @Inject constructor(
    private val hub: AppDataHub, private val repo: ChallengeRepository, private val manager: FrostDeviceManager,
) : ViewModel() {
    private val _state = MutableStateFlow(NewChallengeState())
    val state: StateFlow<NewChallengeState> = _state.asStateFlow()
    private val key = UUID.randomUUID().toString()   // stable across retries → the server de-duplicates

    init {
        viewModelScope.launch {
            runCatching { repo.scheduleDate(ChallengeConstants.DEFAULT_TIMEZONE) }.onSuccess { sd -> _state.update { it.copy(schedule = sd, startDate = it.startDate.ifEmpty { sd.earliestStartDate }) } }
                .onFailure { e -> _state.update { it.copy(error = "Couldn't reach the server for today's date. ${e.message ?: ""}".trim()) } }
        }
        viewModelScope.launch { combine(hub.bindingState, manager.device) { b, d -> b is BindingState.Owned && d != null }.collect { ok -> _state.update { it.copy(deviceReady = ok) } } }
    }

    fun update(f: (NewChallengeState) -> NewChallengeState) = _state.update { f(it).copy(error = null) }
    fun back() = _state.update { it.copy(step = (it.step - 1).coerceAtLeast(1), error = null) }
    fun next() = _state.update { it.copy(step = (it.step + 1).coerceAtMost(3), error = null) }

    fun search() {
        val q = _state.value.query.trim(); val uid = hub.user.value?.uid ?: return
        if (!q.contains('@')) { _state.update { it.copy(error = "Enter your friend's full email address.") }; return }
        _state.update { it.copy(searching = true, error = null) }
        viewModelScope.launch {
            runCatching { repo.searchUsers(uid, q) }
                .onSuccess { r -> _state.update { it.copy(results = r, searching = false, error = if (r.isEmpty()) "No friend with a bound FROST device was found for that email." else null) } }
                .onFailure { e -> _state.update { it.copy(searching = false, error = e.message ?: "Search failed") } }
        }
    }

    fun toggle(u: ChallengeUser) = _state.update {
        val sel = if (it.selected.any { s -> s.uid == u.uid }) it.selected.filterNot { s -> s.uid == u.uid } else if (it.selected.size < ChallengeConstants.MAX_INVITEES) it.selected + u else it.selected
        it.copy(selected = sel)
    }

    fun send() {
        val s = _state.value
        if (s.submitting || !s.step1Valid || !s.step2Valid) return
        _state.update { it.copy(submitting = true, error = null) }
        viewModelScope.launch {
            try {
                val eventId = if (s.includeMe) repo.newDeviceEventId() else null
                val end = s.endDate ?: throw IllegalStateException("Invalid dates")
                val result = repo.create(
                    ChallengeDraftSubmission(s.name.trim().ifEmpty { s.label.trim() }, s.habitDraft, s.startDate, end, s.durationDays, ChallengeConstants.DEFAULT_TIMEZONE,
                        s.selected.map { ChallengeInvitee(it.uid, it.name) }, s.includeMe, eventId), key,
                )
                var msg = "Challenge sent to ${s.selected.size} friend${if (s.selected.size == 1) "" else "s"}."
                if (s.includeMe && result.deviceEventId != null) {
                    try {
                        val snap = ChallengeHabitSnapshot("", s.label.trim(), s.times, s.habitDraft.days, s.displayMin * 60_000L)
                        manager.withSession { it.sendJsonConfiguration(ChallengeDeviceJson.build(listOf(ChallengeDeviceJson.Input(snap, s.startDate, result.endDate, result.deviceEventId)))) }
                        runCatching { repo.reportDeviceSync(result.challengeId, true, result.deviceEventId) }
                    } catch (e: Exception) {
                        runCatching { repo.reportDeviceSync(result.challengeId, false, result.deviceEventId) }
                        msg += " It couldn't be written to your device yet — open the challenge to retry."
                    }
                }
                _state.update { it.copy(submitting = false, doneMessage = msg) }
            } catch (e: Exception) { _state.update { it.copy(submitting = false, error = e.message ?: "Couldn't send the challenge") } }
        }
    }
}

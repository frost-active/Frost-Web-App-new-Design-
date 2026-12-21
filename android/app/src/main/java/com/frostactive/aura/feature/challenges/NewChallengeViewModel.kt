package com.frostactive.aura.feature.challenges

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.frostactive.aura.data.ble.FrostDeviceManager
import com.frostactive.aura.data.model.BindingState
import com.frostactive.aura.data.repo.AppDataHub
import com.frostactive.aura.data.repo.ChallengeRepository
import com.frostactive.aura.data.repo.ChallengeUser
import com.frostactive.aura.data.repo.CreateResult
import com.frostactive.aura.data.repo.ScheduleDate
import com.frostactive.aura.domain.challenge.*
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.model.Weekday
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

/** One unsent challenge in the batch (web: a `ChallengeDraftEntry` plus its `ChallengeDraftSubmission`). */
data class ChallengeDraftForm(
    val id: String,
    val number: Int,
    val name: String = "",
    val label: String = "",
    val times: List<TimeOfDay> = listOf(TimeOfDay(9, 0)),
    val days: Set<Weekday> = Weekday.ALL,
    val displayMin: Int = 1,
    val startDate: String = "",
    val durationDays: Int = 7,
    val includeMe: Boolean = true,
) {
    val habitDraft get() = ChallengeHabitDraft(label.trim(), times, if (days.size >= 7) emptyList() else Weekday.entries.filter { it in days }.map { it.key }, displayMin * 60_000L)
    val endDate: String? get() = runCatching { ChallengeRules.computeEndDate(startDate, durationDays, habitDraft.days) }.getOrNull()
    val title: String get() = name.trim().ifEmpty { label.trim() }.ifEmpty { "Untitled challenge" }
    val habitError: String? get() = when {
        label.isBlank() -> null
        !ChallengeRules.isChallengeableName(label) -> "Pick your own name — built-in habit names like “Hydration” can't be challenges."
        !ChallengeRules.isValidDraft(habitDraft) -> "Use up to ${ChallengeConstants.MAX_LABEL} characters and 1–${ChallengeConstants.MAX_CUES} times."
        else -> null
    }
    fun scheduleError(schedule: ScheduleDate?): String? = schedule?.let { ChallengeRules.scheduleError(startDate, it.today, times, it.currentMinuteOfDay) }
    fun valid(schedule: ScheduleDate?): Boolean = label.isNotBlank() && habitError == null && ChallengeRules.isValidDraft(habitDraft) &&
        startDate.isNotEmpty() && schedule != null && scheduleError(schedule) == null && endDate != null
}

data class NewChallengeState(
    val step: Int = 1,
    val drafts: List<ChallengeDraftForm> = emptyList(),
    val selectedId: String = "",
    val query: String = "",
    val results: List<ChallengeUser> = emptyList(),
    val searching: Boolean = false,
    val selected: List<ChallengeUser> = emptyList(),
    val schedule: ScheduleDate? = null,
    val deviceReady: Boolean = false,
    val submitting: Boolean = false,
    /** Some drafts were already saved by the server: the batch can only be retried, not edited. */
    val locked: Boolean = false,
    val sentIds: Set<String> = emptySet(),
    val progress: String? = null,
    val error: String? = null,
    val doneMessage: String? = null,
) {
    val current: ChallengeDraftForm get() = drafts.firstOrNull { it.id == selectedId } ?: drafts.first()
    val firstIncomplete: ChallengeDraftForm? get() = drafts.firstOrNull { !it.valid(schedule) }
    val includesMe get() = drafts.any { it.includeMe }
    val step1Valid get() = drafts.isNotEmpty() && firstIncomplete == null
    val step2Valid get() = ChallengeRules.isValidInviteeCount(selected.size) && (!includesMe || deviceReady)
}

@HiltViewModel
class NewChallengeViewModel @Inject constructor(
    private val hub: AppDataHub, private val repo: ChallengeRepository, private val manager: FrostDeviceManager,
) : ViewModel() {
    private var nextNumber = 0
    private val _state = MutableStateFlow(newDraft().let { NewChallengeState(drafts = listOf(it), selectedId = it.id) })
    val state: StateFlow<NewChallengeState> = _state.asStateFlow()
    /** One idempotency key per draft, stable across retries → the server de-duplicates a re-sent draft. */
    private val keys = mutableMapOf<String, String>()
    private val created = mutableMapOf<String, CreateResult>()

    init {
        viewModelScope.launch {
            runCatching { repo.scheduleDate(ChallengeConstants.DEFAULT_TIMEZONE) }.onSuccess { sd ->
                _state.update { st -> st.copy(schedule = sd, drafts = st.drafts.map { d -> d.copy(startDate = d.startDate.ifEmpty { sd.earliestStartDate }) }) }
            }.onFailure { e -> _state.update { it.copy(error = "Couldn't reach the server for today's date. ${e.message ?: ""}".trim()) } }
        }
        viewModelScope.launch { combine(hub.bindingState, manager.device) { b, d -> b is BindingState.Owned && d != null }.collect { ok -> _state.update { it.copy(deviceReady = ok) } } }
    }

    private fun newDraft(): ChallengeDraftForm { val n = ++nextNumber; return ChallengeDraftForm(id = "challenge-draft-$n", number = n) }

    /** Edits the selected draft. */
    fun updateDraft(f: (ChallengeDraftForm) -> ChallengeDraftForm) = _state.update { st ->
        if (st.locked || st.submitting) st else st.copy(drafts = st.drafts.map { if (it.id == st.current.id) f(it) else it }, error = null)
    }
    fun setIncludeMe(id: String, on: Boolean) = _state.update { st ->
        if (st.locked || st.submitting) st else st.copy(drafts = st.drafts.map { if (it.id == id) it.copy(includeMe = on) else it }, error = null)
    }
    fun update(f: (NewChallengeState) -> NewChallengeState) = _state.update { f(it).copy(error = null) }

    fun selectDraft(id: String) = _state.update { if (it.submitting || it.drafts.none { d -> d.id == id }) it else it.copy(selectedId = id, error = null) }
    fun addDraft() = _state.update { st ->
        if (st.locked || st.submitting) return@update st
        // New drafts copy the schedule basics of the selected one so a set of related habits is quick to build.
        val d = newDraft().copy(startDate = st.current.startDate.ifEmpty { st.schedule?.earliestStartDate ?: "" }, durationDays = st.current.durationDays, includeMe = st.current.includeMe)
        st.copy(drafts = st.drafts + d, selectedId = d.id, step = 1, error = null)
    }
    fun removeDraft(id: String) = _state.update { st ->
        if (st.locked || st.submitting || st.drafts.size <= 1) return@update st
        val index = st.drafts.indexOfFirst { it.id == id }
        val next = st.drafts.filterNot { it.id == id }
        keys.remove(id)
        st.copy(drafts = next, selectedId = if (st.selectedId == id) next[(index).coerceAtMost(next.size - 1)].id else st.selectedId, error = null)
    }

    fun back() = _state.update { if (it.submitting) it else it.copy(step = (it.step - 1).coerceAtLeast(1), error = null) }
    fun next() = _state.update { st ->
        if (st.step == 1 && st.firstIncomplete != null) st.copy(selectedId = st.firstIncomplete!!.id, error = "Finish “${st.firstIncomplete!!.title}” before choosing friends.")
        else st.copy(step = (st.step + 1).coerceAtMost(3), error = null)
    }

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
        if (it.locked || it.submitting) return@update it
        val sel = if (it.selected.any { s -> s.uid == u.uid }) it.selected.filterNot { s -> s.uid == u.uid } else if (it.selected.size < ChallengeConstants.MAX_INVITEES) it.selected + u else it.selected
        it.copy(selected = sel)
    }

    /**
     * `sendAllChallenges`: saves each draft in order (skipping ones already saved by an earlier attempt), then
     * writes every challenge that includes you to the device in one combined JSON and reports the sync status.
     */
    fun sendAll() {
        val s = _state.value
        if (s.submitting || !s.step1Valid || !s.step2Valid) return
        _state.update { it.copy(submitting = true, error = null, progress = "Preparing all challenges…") }
        viewModelScope.launch {
            val total = s.drafts.size
            try {
                for ((index, d) in s.drafts.withIndex()) {
                    if (created.containsKey(d.id)) continue
                    val server = repo.scheduleDate(ChallengeConstants.DEFAULT_TIMEZONE)
                    ChallengeRules.scheduleError(d.startDate, server.today, d.times, server.currentMinuteOfDay)?.let { throw IllegalStateException("${d.title}: $it") }
                    val end = d.endDate ?: throw IllegalStateException("${d.title}: invalid dates")
                    _state.update { it.copy(progress = "Sending challenge ${index + 1} of $total…") }
                    val eventId = if (d.includeMe) repo.newDeviceEventId() else null
                    val key = keys.getOrPut(d.id) { UUID.randomUUID().toString() }
                    val result = repo.create(
                        ChallengeDraftSubmission(d.name.trim().ifEmpty { d.label.trim() }, d.habitDraft, d.startDate, end, d.durationDays, ChallengeConstants.DEFAULT_TIMEZONE,
                            s.selected.map { ChallengeInvitee(it.uid, it.name) }, d.includeMe, eventId), key,
                    )
                    created[d.id] = result
                    _state.update { it.copy(locked = true, sentIds = it.sentIds + d.id) }
                }

                val friends = "${s.selected.size} friend${if (s.selected.size == 1) "" else "s"}"
                var msg = if (total == 1) "Challenge sent to $friends." else "Sent $total challenges to $friends."
                val mine = s.drafts.filter { it.includeMe }.mapNotNull { d -> created[d.id]?.let { r -> r.deviceEventId?.let { id -> Triple(d, r, id) } } }
                if (mine.isNotEmpty()) {
                    _state.update { it.copy(progress = "Syncing ${mine.size} challenge event${if (mine.size == 1) "" else "s"} to your device…") }
                    val inputs = mine.map { (d, r, id) -> ChallengeDeviceJson.Input(ChallengeHabitSnapshot("", d.label.trim(), d.times, d.habitDraft.days, d.displayMin * 60_000L), d.startDate, r.endDate, id) }
                    val ok = try { manager.withSession { it.sendJsonConfiguration(ChallengeDeviceJson.build(inputs)) }; true } catch (e: Exception) { false }
                    mine.forEach { (_, r, id) -> runCatching { repo.reportDeviceSync(r.challengeId, ok, id) } }
                    msg += if (ok) " Synced ${mine.size} device event${if (mine.size == 1) "" else "s"}."
                    else " ${if (mine.size == 1) "It" else "They"} couldn't be written to your device yet — open the challenge to retry."
                }
                _state.update { it.copy(submitting = false, progress = null, doneMessage = msg) }
            } catch (e: Exception) {
                val saved = created.size
                val prefix = if (saved > 0) "$saved of $total saved. " else ""
                _state.update { it.copy(submitting = false, progress = null, error = prefix + (e.message ?: "Couldn't send the challenges")) }
            }
        }
    }
}

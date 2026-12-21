package com.frostactive.aura.feature.habits

import com.frostactive.aura.domain.music.MusicCategory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.frostactive.aura.data.ble.ConnectionState
import com.frostactive.aura.data.ble.FrostDeviceManager
import com.frostactive.aura.data.repo.AppDataHub
import com.frostactive.aura.data.repo.SavedState
import com.frostactive.aura.data.repo.SyncUiState
import com.frostactive.aura.domain.habit.Habit
import com.frostactive.aura.domain.habit.HabitDerivation
import com.frostactive.aura.domain.habit.HabitKind
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.model.Weekday
import com.frostactive.aura.domain.schedule.DeviceSchedule
import com.frostactive.aura.domain.schedule.ScheduleEdits
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject

data class HabitsUiState(
    val schedule: DeviceSchedule = DeviceSchedule.factoryDefault(),
    val habits: List<Habit> = emptyList(),
    val addable: List<HabitKind> = emptyList(),
    val saved: SavedState = SavedState.Loading,
    val dirty: Boolean = false,
    val sync: SyncUiState = SyncUiState.Idle,
    val connected: Boolean = false,
    val now: TimeOfDay = TimeOfDay(0, 0),
)

@HiltViewModel
class HabitsViewModel @Inject constructor(private val hub: AppDataHub, manager: FrostDeviceManager) : ViewModel() {

    val state: StateFlow<HabitsUiState> = combine(hub.draft, hub.saved, hub.dirty, hub.syncState, manager.state) { d, saved, dirty, sync, conn ->
        val habits = HabitDerivation.derive(d)
        val listedKinds = habits.map { it.kind }.toSet()
        // meds/custom can be added any number of times; the rest only once
        val addable = HabitKind.entries.filter { it == HabitKind.MEDS || it == HabitKind.CUSTOM || it !in listedKinds }
        val t = LocalTime.now()
        HabitsUiState(d, habits, addable, saved, dirty, sync, conn is ConnectionState.Ready, TimeOfDay(t.hour, t.minute))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HabitsUiState())

    fun edit(f: (DeviceSchedule) -> DeviceSchedule) = hub.edit(f)

    /** Adds a habit of [kind]; returns the id of the new habit so the UI can open its editor. */
    fun addHabit(kind: HabitKind): String {
        var id = kind.idPrefix()
        when (kind) {
            HabitKind.MEDS -> hub.edit { s -> ScheduleEdits.addMedicine(s, LocalDate.now()).also { id = it.second }.first }
            HabitKind.CUSTOM -> hub.edit { s -> ScheduleEdits.addCustom(s, LocalTime.now()).also { id = it.second }.first }
            else -> hub.edit { ScheduleEdits.add(it, id) }
        }
        return id
    }

    fun setEnabled(id: String, on: Boolean) = hub.edit { ScheduleEdits.setEnabled(it, id, on) }
    fun remove(id: String) = hub.edit { ScheduleEdits.remove(it, id) }
    fun undo() = hub.undoEdits()
    fun sync() { viewModelScope.launch { hub.syncSchedule() } }
    fun clearSync() = hub.clearSyncState()

    fun setTimes(id: String, t: List<TimeOfDay>) = hub.edit { ScheduleEdits.setTimes(it, id, t) }
    fun addCue(id: String) = hub.edit { ScheduleEdits.addCue(it, id) }
    fun removeCue(id: String, t: TimeOfDay) = hub.edit { ScheduleEdits.removeCue(it, id, t) }
    fun changeCue(id: String, from: TimeOfDay, to: TimeOfDay) = hub.edit { ScheduleEdits.changeCue(it, id, from, to) }
    fun toggleDay(id: String, d: Weekday) = hub.edit { ScheduleEdits.toggleDay(it, id, d) }
    fun setDuration(id: String, m: Int) = hub.edit { ScheduleEdits.setDurationMinutes(it, id, m) }
    fun setStreak(id: String, n: Int) = hub.edit { ScheduleEdits.setStreakDays(it, id, n, LocalDate.now()) }
    fun setLabel(id: String, l: String) = hub.edit { ScheduleEdits.setLabel(it, id, l) }
    fun setGoal(ml: Int) = hub.edit { ScheduleEdits.setGoal(it, ml) }
    fun setPomodoro(focus: Int? = null, brk: Int? = null, cycles: Int? = null) = hub.edit { ScheduleEdits.setPomodoro(it, focus, brk, cycles) }
    fun setMusicTracks(c: MusicCategory, ids: List<Int>) = hub.edit { ScheduleEdits.setMusicTracks(it, c, ids) }
    fun setBottleInterval(d: Int) = hub.edit { ScheduleEdits.setBottleInterval(it, d) }
    fun setOneOff(id: String, oneOff: Boolean) = hub.edit { ScheduleEdits.setCustomOneOff(it, id, oneOff, LocalDate.now()) }
    fun setCustomDate(id: String, d: LocalDate) = hub.edit { ScheduleEdits.setCustomDate(it, id, d) }
    fun setMedStart(id: String, d: LocalDate) = hub.edit { ScheduleEdits.setMedicineStart(it, id, d) }
}

private fun HabitKind.idPrefix(): String = when (this) {
    HabitKind.WATER -> "water"; HabitKind.EYE -> "eye"; HabitKind.STRETCH -> "stretch"; HabitKind.WALK -> "walk"
    HabitKind.MEDITATION -> "meditation"; HabitKind.CLEAN -> "clean"; HabitKind.HEALING -> "healing"; HabitKind.POMODORO -> "pomodoro"
    HabitKind.MEDS -> "meds"; HabitKind.CUSTOM -> "custom"
}

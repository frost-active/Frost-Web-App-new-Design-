package com.frostactive.aura.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.frostactive.aura.data.ble.ConnectionState
import com.frostactive.aura.data.ble.FrostDeviceManager
import com.frostactive.aura.data.model.AuthUser
import com.frostactive.aura.data.model.BindingState
import com.frostactive.aura.data.repo.AppDataHub
import com.frostactive.aura.data.repo.SavedState
import com.frostactive.aura.domain.habit.*
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.stats.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject

data class HabitProgress(val habit: Habit, val done: Int, val streak: Int, val tracked: Boolean) {
    val fraction: Float get() = if (habit.target > 0) (done.toFloat() / habit.target).coerceIn(0f, 1f) else 0f
    val complete: Boolean get() = tracked && done >= habit.target
}

data class HomeUiState(
    val user: AuthUser? = null,
    val connection: ConnectionState = ConnectionState.Idle,
    val binding: BindingState = BindingState.Unknown,
    val hasSchedule: Boolean = false,
    val loadingSchedule: Boolean = true,
    val scheduleError: String? = null,
    val today: List<HabitProgress> = emptyList(),
    val adherenceToday: Float = 0f,
    val hasAckData: Boolean = false,
    val hydrationMl: Int = 0,
    val hydrationGoal: Int = StatsMath.DEFAULT_GOAL_ML,
    val next: Cue? = null,
    val minutesToNext: Int = 0,
    val unread: Int = 0,
    val dirty: Boolean = false,
    val bestStreak: Int = 0,
    val updateAvailable: Boolean = false,
)

@HiltViewModel
class HomeViewModel @Inject constructor(private val hub: AppDataHub, manager: FrostDeviceManager) : ViewModel() {

    /** Ticks every minute so "next reminder" and "today" stay current. */
    private val clock = flow { while (true) { emit(java.time.LocalDateTime.now()); kotlinx.coroutines.delay(30_000) } }

    val state: StateFlow<HomeUiState> = combine(
        listOf(hub.user, manager.state, hub.bindingState, hub.saved, hub.draft, hub.stats, hub.notifications, hub.dirty, clock, hub.deviceDoc),
    ) { v ->
        @Suppress("UNCHECKED_CAST")
        val saved = v[3] as SavedState
        val draft = v[4] as com.frostactive.aura.domain.schedule.DeviceSchedule
        val stats = v[5] as List<DayStats>
        val notes = v[6] as List<com.frostactive.aura.data.repo.ChallengeNotification>
        val now = v[8] as java.time.LocalDateTime
        val doc = v[9] as com.frostactive.aura.data.model.DeviceDoc
        val today = now.toLocalDate()
        val habits = HabitDerivation.derive(draft)
        val dayStats = StatsMath.forDate(stats, today)
        val history = stats.mapNotNull { d -> d.localDate?.let { it to d } }.toMap()
        val due = Timeline.dueToday(habits, today)
        val progress = due.map { h ->
            val st = HabitDerivation.streak(h, history, today)
            HabitProgress(h, HabitDerivation.progress(h, dayStats), st.current, HabitDerivation.isTracked(h.kind))
        }
        val tracked = progress.filter { it.tracked }
        val ackDue = dayStats?.let { d ->
            StatCategory.entries.filter { it != StatCategory.WATER }.sumOf { it.ack(d) + it.miss(d) }
        } ?: 0
        val ackDone = dayStats?.let { d -> StatCategory.entries.filter { it != StatCategory.WATER }.sumOf { it.ack(d) } } ?: 0
        val nowTod = TimeOfDay(now.hour, now.minute)
        val next = Timeline.next(habits, today, nowTod)
        HomeUiState(
            user = v[0] as AuthUser?, connection = v[1] as ConnectionState, binding = v[2] as BindingState,
            hasSchedule = saved is SavedState.Ready, loadingSchedule = saved is SavedState.Loading,
            scheduleError = (saved as? SavedState.Error)?.message,
            today = progress,
            adherenceToday = when {
                ackDue > 0 -> ackDone.toFloat() / ackDue
                tracked.isNotEmpty() -> tracked.count { it.complete }.toFloat() / tracked.size
                else -> 0f
            },
            hasAckData = dayStats != null,
            hydrationMl = dayStats?.hydMl ?: 0,
            hydrationGoal = StatsMath.dailyGoal(draft.goalMl.takeIf { habits.any { h -> h.kind == HabitKind.WATER } } ?: doc.dailyGoalMl, stats),
            next = next, minutesToNext = next?.let { Timeline.minutesUntil(it, nowTod) } ?: 0,
            unread = notes.count { it.unread }, dirty = v[7] as Boolean,
            bestStreak = progress.maxOfOrNull { it.streak } ?: 0,
            updateAvailable = doc.firmwareUpdateAvailable,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    suspend fun refreshStats() = hub.syncStatistics()
}

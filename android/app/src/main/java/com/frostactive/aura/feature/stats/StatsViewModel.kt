package com.frostactive.aura.feature.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.frostactive.aura.data.ble.FrostDeviceManager
import com.frostactive.aura.data.repo.AppDataHub
import com.frostactive.aura.data.repo.DeviceRepository
import com.frostactive.aura.domain.ble.FrostProtocol
import com.frostactive.aura.domain.habit.Habit
import com.frostactive.aura.domain.habit.HabitDerivation
import com.frostactive.aura.domain.habit.HabitKind
import com.frostactive.aura.domain.schedule.ScheduleEdits
import com.frostactive.aura.domain.stats.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

data class CategoryRow(val category: StatCategory, val kind: HabitKind, val stat: CategoryStat, val active: Boolean)

data class StatsUiState(
    val range: StatsRange = StatsRange.WEEK,
    val hasData: Boolean = false,
    val records: List<DayStats> = emptyList(),
    val overall: CategoryStat = CategoryStat(0.0, 0, 0, 0),
    val categories: List<CategoryRow> = emptyList(),
    val hydration: HydrationSummary = HydrationSummary(emptyList(), emptyList(), StatsMath.DEFAULT_GOAL_ML, StatsMath.DEFAULT_GOAL_ML, 0, 0, 0),
    val todayMl: Int = 0,
    val goalMl: Int = StatsMath.DEFAULT_GOAL_ML,
    val report: ReportBuilder.Report = ReportBuilder.Report("", emptyList()),
    val achievements: List<Achievement> = emptyList(),
    val habits: List<Habit> = emptyList(),
    val busy: Boolean = false,
    val error: String? = null,
    val connected: Boolean = false,
)

private fun HabitKind.stat(): StatCategory? = when (this) {
    HabitKind.WATER -> StatCategory.WATER; HabitKind.MEDS -> StatCategory.MEDS; HabitKind.EYE -> StatCategory.EYE
    HabitKind.STRETCH -> StatCategory.STRETCH; HabitKind.WALK -> StatCategory.WALK; HabitKind.MEDITATION -> StatCategory.MEDITATION
    HabitKind.CUSTOM -> StatCategory.CUSTOM; else -> null
}

fun StatCategory.habitKind(): HabitKind = when (this) {
    StatCategory.WATER -> HabitKind.WATER; StatCategory.MEDS -> HabitKind.MEDS; StatCategory.EYE -> HabitKind.EYE
    StatCategory.STRETCH -> HabitKind.STRETCH; StatCategory.WALK -> HabitKind.WALK; StatCategory.MEDITATION -> HabitKind.MEDITATION
    StatCategory.CUSTOM -> HabitKind.CUSTOM
}

@HiltViewModel
class StatsViewModel @Inject constructor(
    private val hub: AppDataHub, private val manager: FrostDeviceManager, private val devices: DeviceRepository,
) : ViewModel() {
    private val range = MutableStateFlow(StatsRange.WEEK)
    fun setRange(r: StatsRange) { range.value = r }

    val state: StateFlow<StatsUiState> = combine(range, hub.stats, hub.draft, hub.statsBusy, hub.statsError, manager.device, hub.challenges, hub.user) { arr ->
        @Suppress("UNCHECKED_CAST")
        val r = arr[0] as StatsRange; val all = arr[1] as List<DayStats>
        val draft = arr[2] as com.frostactive.aura.domain.schedule.DeviceSchedule
        val habits = HabitDerivation.derive(draft)
        val activeCats = habits.filter { it.enabled }.mapNotNull { it.kind.stat() }.toSet()
        val records = StatsMath.recordsForRange(all, r)
        val rows = StatCategory.entries.map { c -> CategoryRow(c, c.habitKind(), StatsMath.categoryStat(records, c), c in activeCats) }
        val goalMl = if (habits.any { it.kind == HabitKind.WATER }) draft.goalMl else null
        val hyd = StatsMath.hydration(all, r, goalMl)
        val history = all.mapNotNull { d -> d.localDate?.let { it to d } }.toMap()
        val today = LocalDate.now()
        val best = habits.maxOfOrNull { HabitDerivation.streak(it, history, today).best } ?: 0
        StatsUiState(
            range = r, hasData = all.isNotEmpty(), records = records,
            overall = StatsMath.overallAdherence(records, activeCats.ifEmpty { StatCategory.entries.filter { it != StatCategory.WATER }.toSet() }),
            categories = rows, hydration = hyd, todayMl = StatsMath.forDate(all, today)?.hydMl ?: 0,
            goalMl = StatsMath.dailyGoal(goalMl, all),
            report = ReportBuilder.build(r, all, activeCats.ifEmpty { StatCategory.entries.toSet() }, goalMl),
            achievements = Achievements.compute(all, goalMl, best, arr[6] as List<com.frostactive.aura.domain.challenge.Challenge>, (arr[7] as com.frostactive.aura.data.model.AuthUser?)?.uid),
            habits = habits, busy = arr[3] as Boolean, error = arr[4] as String?, connected = arr[5] != null,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StatsUiState())

    fun refresh() { viewModelScope.launch { hub.syncStatistics() } }

    /**
     * Hydration goal, as the web app does it: set it in the draft; if the device is connected also send `SET:GOAL`
     * and save `dailyGoalMl` to the device document.
     */
    fun applyGoal(ml: Int, onMessage: (String) -> Unit) {
        hub.edit { ScheduleEdits.setGoal(it, ml) }
        val goal = hub.draft.value.goalMl
        viewModelScope.launch {
            val uid = hub.user.value?.uid; val mac = manager.device.value?.mac
            if (uid == null || mac == null) { onMessage("Goal updated. Connect your device and sync to apply it."); return@launch }
            try {
                manager.withSession { it.command(FrostProtocol.setGoal(goal)) }
                runCatching { devices.saveDailyGoal(uid, mac, goal) }.onFailure { onMessage("Goal was set on your device, but couldn't be saved to the cloud") }
                onMessage("Hydration goal set to $goal ml")
            } catch (e: Exception) { onMessage(e.message ?: "The goal could not be sent to your device") }
        }
    }
}

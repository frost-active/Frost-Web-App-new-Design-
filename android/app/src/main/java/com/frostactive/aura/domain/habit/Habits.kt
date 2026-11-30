package com.frostactive.aura.domain.habit

import com.frostactive.aura.domain.model.DateWindow
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.model.Weekday
import com.frostactive.aura.domain.schedule.*
import com.frostactive.aura.domain.stats.DayStats
import java.time.LocalDate

enum class HabitKind(val label: String, val unit: String) {
    WATER("Hydration", "ml"), MEDS("Medication", "doses"), EYE("Eye break", "breaks"),
    STRETCH("Stretch", "stretches"), WALK("Walk", "walks"), MEDITATION("Meditation", "sessions"),
    CLEAN("Bottle Clean", "rinses"), HEALING("Healing", "sessions"), POMODORO("Pomodoro", "sprints"),
    CUSTOM("Habit", "times"),
}

/** A habit as the user sees it: one per category, except medication (per medicine) and custom (per habit). */
data class Habit(
    val id: String,
    val kind: HabitKind,
    val name: String,               // habit type ("Hydration") or the medicine/habit label
    val times: List<TimeOfDay>,
    val days: Set<Weekday>,
    val enabled: Boolean,
    val target: Int,
    val durationMin: Double,
    val window: DateWindow?,
    val groupId: String? = null,    // medicine / custom id
    val groupIndex: Int = -1,       // index among *emitted* medicines / custom events (matches device stat entries)
    val challengeLocked: Boolean = false,
    val customType: CustomType? = null,
    val customDate: LocalDate? = null,
) {
    val isParked: Boolean get() = !enabled
    val streakDays: Int get() = window?.activeDays(days) ?: DateWindow.DEFAULT_STREAK_DAYS
}

object HabitDerivation {
    /** Habits on the "Your habits" list, in dial order. Challenge-managed device events are hidden (as in the web app). */
    fun derive(s: DeviceSchedule): List<Habit> {
        val out = mutableListOf<Habit>()
        fun win(h: WindowHabit, kind: HabitKind) {
            if (!s.isListed(h.kind.habitId)) return
            val target = if (kind == HabitKind.WATER) maxOf(1, s.goalMl) else maxOf(1, h.times.size)
            out += Habit(h.kind.habitId, kind, kind.label, h.times.sortedBy { it.totalMinutes }, h.days, h.enabled, target, h.displayMs / 60000.0, h.window)
        }
        win(s.hydration, HabitKind.WATER)
        emittedMedicines(s).forEachIndexed { idx, m ->
            out += Habit("meds:${m.id}", HabitKind.MEDS, m.label.ifBlank { "Medication" }, m.doses.sortedBy { it.totalMinutes }, m.days,
                s.medication.enabled && m.enabled, maxOf(1, m.doses.size), s.medication.displayMs / 60000.0, m.window,
                groupId = m.id, groupIndex = idx)
        }
        win(s.eye, HabitKind.EYE); win(s.stretch, HabitKind.STRETCH); win(s.walk, HabitKind.WALK)
        if (s.isListed("meditation")) {
            val m = s.meditation
            out += Habit("meditation", HabitKind.MEDITATION, "Meditation", listOf(m.start), m.days, m.enabled, 1, m.durationMin, m.window)
        }
        emittedCustom(s).forEachIndexed { idx, c ->
            if (c.challenge?.isDeviceEvent == true) return@forEachIndexed
            out += Habit("custom:${c.id}", HabitKind.CUSTOM, c.label.ifBlank { "Habit" }, c.times.sortedBy { it.totalMinutes }, c.days,
                s.custom.enabled && c.enabled, 1, c.displayMs / 60000.0, c.window, groupId = c.id, groupIndex = idx,
                challengeLocked = c.challenge != null && !c.challenge.isExpired, customType = c.type, customDate = c.date)
        }
        if (s.isListed("clean")) {
            val b = s.bottleClean
            out += Habit("clean", HabitKind.CLEAN, "Bottle Clean", listOf(b.time), Weekday.ALL, b.enabled, 1, b.displayMs / 60000.0, b.window)
        }
        if (s.isListed("healing")) {
            val h = s.healing
            out += Habit("healing", HabitKind.HEALING, "Healing", h.starts.sortedBy { it.totalMinutes }, h.days, h.enabled, maxOf(1, h.starts.size), h.durationMin.toDouble(), null)
        }
        if (s.isListed("pomodoro")) {
            val p = s.pomodoro
            out += Habit("pomodoro", HabitKind.POMODORO, "Pomodoro", p.starts.sortedBy { it.totalMinutes }, p.days, p.enabled,
                maxOf(1, p.starts.size * p.cycles), p.sessionMinutes.toDouble(), p.window)
        }
        return out
    }

    /** Medicines in the order they are written to the device (listed + with doses). Device stat entries follow this order. */
    fun emittedMedicines(s: DeviceSchedule): List<Medicine> =
        s.medication.medicines.filter { s.isListed("meds:${it.id}") && it.doses.isNotEmpty() }

    fun emittedCustom(s: DeviceSchedule): List<CustomHabit> =
        s.custom.events.filter { (it.challenge?.isDeviceEvent == true || s.isListed("custom:${it.id}")) && !(it.challenge?.isDeviceEvent == true && it.challenge.isExpired) }

    /** Acknowledged count for a habit on a given day, clamped to its target (hydration is scored in ml). */
    fun progress(h: Habit, day: DayStats?): Int {
        if (day == null) return 0
        val raw = when (h.kind) {
            HabitKind.WATER -> day.hydMl
            HabitKind.MEDS -> day.medEntries.getOrNull(h.groupIndex)?.ack ?: 0
            HabitKind.CUSTOM -> day.custEntries.getOrNull(h.groupIndex)?.ack ?: 0
            HabitKind.EYE -> day.eyeAck; HabitKind.STRETCH -> day.strAck; HabitKind.WALK -> day.walkAck
            HabitKind.MEDITATION -> day.meditAck
            HabitKind.CLEAN, HabitKind.HEALING, HabitKind.POMODORO -> 0   // the device keeps no counters for these
        }
        return raw.coerceIn(0, h.target)
    }

    /** Whether the device reports acknowledgements for this habit at all. */
    fun isTracked(kind: HabitKind): Boolean = kind !in setOf(HabitKind.CLEAN, HabitKind.HEALING, HabitKind.POMODORO)

    /** Is this habit scheduled on [date] (weekday, validity window, one-off date, bottle-clean interval)? */
    fun isDue(h: Habit, date: LocalDate, cleanAnchor: LocalDate? = null, cleanEveryDays: Int = 1): Boolean {
        h.window?.let { if (date.isBefore(it.start) || date.isAfter(it.end)) return false }
        if (h.kind == HabitKind.CUSTOM && h.customType == CustomType.ABSOLUTE) return h.customDate == date
        if (h.days.isNotEmpty() && Weekday.of(date) !in h.days) return false
        if (h.kind == HabitKind.CLEAN && cleanEveryDays > 1 && cleanAnchor != null) {
            val age = java.time.temporal.ChronoUnit.DAYS.between(cleanAnchor, date)
            if (age < 0 || age % cleanEveryDays != 0L) return false
        }
        return true
    }

    /** "Day N" of a habit: scheduled active days since its window started, capped at the window length (0 before it starts). */
    fun dayNumber(h: Habit, today: LocalDate): Pair<Int, Int> {
        val w = h.window ?: return 0 to DateWindow.DEFAULT_STREAK_DAYS
        val total = w.activeDays(h.days)
        if (w.start.isAfter(today)) return 0 to total
        val active = if (h.days.isEmpty()) Weekday.ALL else h.days
        var day = 0; var cursor = w.start
        while (!cursor.isAfter(today) && day < total) { if (Weekday.of(cursor) in active) day++; cursor = cursor.plusDays(1) }
        return day to total
    }

    data class Streak(val current: Int, val best: Int)

    /** Consecutive due days (ending today if already done, else yesterday) on which the habit's target was met. */
    fun streak(h: Habit, history: Map<LocalDate, DayStats>, today: LocalDate): Streak {
        if (!isTracked(h.kind)) return Streak(0, 0)
        val doneToday = progress(h, history[today]) >= h.target
        var current = 0
        var cursor = today.minusDays(1)
        var guard = 0
        while (guard++ < 400) {
            if (!isDue(h, cursor)) { cursor = cursor.minusDays(1); if (history.keys.none { it <= cursor }) break; continue }
            val day = history[cursor] ?: break
            if (progress(h, day) < h.target) break
            current++; cursor = cursor.minusDays(1)
        }
        if (doneToday) current++
        var best = 0; var run = 0
        history.keys.sorted().forEach { d ->
            if (!isDue(h, d)) return@forEach
            if (progress(h, history[d]) >= h.target) { run++; best = maxOf(best, run) } else run = 0
        }
        return Streak(current, maxOf(best, current))
    }
}

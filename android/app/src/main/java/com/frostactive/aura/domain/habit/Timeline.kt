package com.frostactive.aura.domain.habit

import com.frostactive.aura.domain.model.TimeOfDay
import java.time.LocalDate

data class Cue(val habit: Habit, val time: TimeOfDay)

object Timeline {
    /** Habits that are on and scheduled today. */
    fun dueToday(habits: List<Habit>, today: LocalDate): List<Habit> =
        habits.filter { it.enabled && HabitDerivation.isDue(it, today) }

    /** Every cue still ahead of [now] today, soonest first. */
    fun upcoming(habits: List<Habit>, today: LocalDate, now: TimeOfDay): List<Cue> =
        dueToday(habits, today).flatMap { h -> h.times.map { Cue(h, it) } }
            .filter { it.time.totalMinutes >= now.totalMinutes }.sortedBy { it.time.totalMinutes }

    fun next(habits: List<Habit>, today: LocalDate, now: TimeOfDay): Cue? = upcoming(habits, today, now).firstOrNull()

    /** Minutes from [now] until [cue]. */
    fun minutesUntil(cue: Cue, now: TimeOfDay): Int = cue.time.totalMinutes - now.totalMinutes
}

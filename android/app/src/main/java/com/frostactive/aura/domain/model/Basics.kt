package com.frostactive.aura.domain.model

import java.time.LocalDate

/** Wall-clock time with minute precision (the device stores {h, m}). */
data class TimeOfDay(val hour: Int, val minute: Int) : Comparable<TimeOfDay> {
    val totalMinutes: Int get() = hour * 60 + minute
    override fun compareTo(other: TimeOfDay): Int = totalMinutes.compareTo(other.totalMinutes)
    /** "HH:mm" */
    fun format(): String = "%02d:%02d".format(hour, minute)
    /** Hours as a fraction (the web app's dial unit). */
    val asHours: Double get() = hour + minute / 60.0

    companion object {
        /** Wraps into 0..1439 like the web exporter does for `59.99 min -> m:60`. */
        fun ofMinutes(total: Int): TimeOfDay {
            val t = ((total % 1440) + 1440) % 1440
            return TimeOfDay(t / 60, t % 60)
        }
    }
}

/** Order matches the device JSON samples: Monday first. */
enum class Weekday(val key: String, val jsIndex: Int) {
    MON("mon", 1), TUE("tue", 2), WED("wed", 3), THU("thu", 4), FRI("fri", 5), SAT("sat", 6), SUN("sun", 0);

    companion object {
        val ALL: Set<Weekday> = entries.toSet()
        fun fromKey(key: String): Weekday? = entries.firstOrNull { it.key == key }
        /** java.time.DayOfWeek (Mon=1..Sun=7) */
        fun of(date: LocalDate): Weekday = entries.first { it.jsIndex == date.dayOfWeek.value % 7 }
    }
}

/** Inclusive validity window of a habit inside the device JSON (`start_date` / `end_date`). */
data class DateWindow(val start: LocalDate, val end: LocalDate) {
    val isValid: Boolean get() = !end.isBefore(start)

    /** Number of active weekdays between start and end (the habit's "streak length"). Empty set = every day. */
    fun activeDays(days: Set<Weekday>): Int {
        if (!isValid) return 0
        val active = if (days.isEmpty()) Weekday.ALL else days
        var count = 0
        var cursor = start
        var guard = 0
        while (!cursor.isAfter(end) && guard < MAX_SCAN) {
            if (Weekday.of(cursor) in active) count++
            cursor = cursor.plusDays(1)
            guard++
        }
        return count
    }

    companion object {
        const val MAX_SCAN = 400

        /** The date the Nth active day lands on, counting forward from [start] (inclusive). */
        fun streakEnd(start: LocalDate, streakDays: Int, days: Set<Weekday>): LocalDate {
            val active = if (days.isEmpty()) Weekday.ALL else days
            var d = start
            var count = 0
            var result = d
            var guard = 0
            while (count < streakDays && guard < 5000) {
                if (Weekday.of(d) in active) { count++; result = d }
                if (count < streakDays) d = d.plusDays(1)
                guard++
            }
            return result
        }

        /** Default web-app window: 21 active days starting at [start]. */
        fun default(start: LocalDate, days: Set<Weekday>, streakDays: Int = DEFAULT_STREAK_DAYS) =
            DateWindow(start, streakEnd(start, streakDays, days))

        const val DEFAULT_STREAK_DAYS = 21
        const val MIN_STREAK_DAYS = 1
        const val MAX_STREAK_DAYS = 90
    }
}

/** Result type used by repositories/use-cases. */
sealed interface Outcome<out T> {
    data class Success<T>(val value: T) : Outcome<T>
    data class Failure(val message: String, val cause: Throwable? = null) : Outcome<Nothing>
}

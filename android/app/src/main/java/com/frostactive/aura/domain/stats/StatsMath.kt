package com.frostactive.aura.domain.stats

import java.time.LocalDate
import java.time.YearMonth

enum class StatsRange(val label: String) { DAY("Day"), WEEK("Week"), MONTH("Month") }

/** The categories that have acknowledgement counters on the device. */
enum class StatCategory(val label: String, val habitId: String) {
    WATER("Hydration", "water"), MEDS("Medication", "meds"), EYE("Eye break", "eye"),
    STRETCH("Stretch", "stretch"), WALK("Walk", "walk"), MEDITATION("Meditation", "meditation"), CUSTOM("Custom", "custom");

    fun ack(d: DayStats): Int = when (this) {
        WATER -> d.hydAck; MEDS -> d.medAck; EYE -> d.eyeAck; STRETCH -> d.strAck
        WALK -> d.walkAck; MEDITATION -> d.meditAck; CUSTOM -> d.custAck
    }
    fun miss(d: DayStats): Int = when (this) {
        WATER -> d.hydMiss; MEDS -> d.medMiss; EYE -> d.eyeMiss; STRETCH -> d.strMiss
        WALK -> d.walkMiss; MEDITATION -> d.meditMiss; CUSTOM -> d.custMiss
    }
}

data class CategoryStat(val rate: Double, val done: Int, val due: Int, val miss: Int)

data class HydrationSummary(
    val series: List<Int>, val dates: List<String>, val dailyGoal: Int, val periodGoal: Int,
    val total: Int, val goalMetDays: Int, val streak: Int,
) {
    val percentOfPeriod: Int get() = if (periodGoal > 0) Math.round(total.toDouble() / periodGoal * 100).toInt() else 0
}

/** Port of the statistics maths in legacy.ts (range slicing, adherence, hydration KPIs). */
object StatsMath {
    const val DEFAULT_GOAL_ML = 2000

    /** `statRecordsForRange`: the LAST 1 / 7 / 30 stored records (not calendar days), as the web app does. */
    fun recordsForRange(all: List<DayStats>, range: StatsRange): List<DayStats> {
        val sorted = all.sortedBy { it.date }
        return when (range) { StatsRange.DAY -> sorted.takeLast(1); StatsRange.WEEK -> sorted.takeLast(7); StatsRange.MONTH -> sorted.takeLast(30) }
    }

    fun ackPct(ack: Int, miss: Int): Double {
        val a = maxOf(0, ack); val due = a + maxOf(0, miss)
        return if (due > 0) a.toDouble() / due else 0.0
    }

    fun categoryStat(records: List<DayStats>, cat: StatCategory): CategoryStat {
        var done = 0; var miss = 0
        records.forEach { done += maxOf(0, cat.ack(it)); miss += maxOf(0, cat.miss(it)) }
        val due = done + miss
        return CategoryStat(if (due > 0) done.toDouble() / due else 0.0, done, due, miss)
    }

    /** Overall adherence across the categories that are switched on (and have counters). */
    fun overallAdherence(records: List<DayStats>, active: Collection<StatCategory>): CategoryStat {
        var done = 0; var due = 0; var miss = 0
        active.forEach { c -> val s = categoryStat(records, c); done += s.done; due += s.due; miss += s.miss }
        return CategoryStat(if (due > 0) done.toDouble() / due else 0.0, done, due, miss)
    }

    /** Goal for the day: schedule goal, else the latest record's goal, else 2000 ml. */
    fun dailyGoal(scheduleGoalMl: Int?, all: List<DayStats>): Int {
        if (scheduleGoalMl != null && scheduleGoalMl > 0) return scheduleGoalMl
        val latest = all.maxByOrNull { it.date }?.hydGoalMl ?: 0
        return if (latest > 0) latest else DEFAULT_GOAL_ML
    }

    fun hydration(all: List<DayStats>, range: StatsRange, scheduleGoalMl: Int?): HydrationSummary {
        val daily = dailyGoal(scheduleGoalMl, all)
        val records = recordsForRange(all, range)
        val daysInMonth = all.maxByOrNull { it.date }?.localDate?.let { YearMonth.from(it).lengthOfMonth() }
            ?: YearMonth.now().lengthOfMonth()
        val period = when (range) { StatsRange.DAY -> daily; StatsRange.WEEK -> daily * 7; StatsRange.MONTH -> daily * daysInMonth }
        val series = if (records.isEmpty() && range == StatsRange.DAY) listOf(0) else records.map { it.hydMl }
        var streak = 0
        for (i in series.indices.reversed()) { if (series[i] >= daily) streak++ else break }
        return HydrationSummary(series, records.map { it.date }, daily, period, series.sum(), series.count { it >= daily }, streak)
    }

    fun forDate(all: List<DayStats>, date: LocalDate): DayStats? = all.firstOrNull { it.date == date.toString() }
}

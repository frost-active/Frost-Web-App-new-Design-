package com.frostactive.aura.domain.stats

import com.frostactive.aura.domain.challenge.Challenge
import com.frostactive.aura.domain.challenge.ChallengeStatus

/** Plain-text daily / weekly / monthly report (shared through the Android share sheet). */
object ReportBuilder {
    data class Report(val title: String, val lines: List<String>) { fun asText() = (listOf(title, "") + lines).joinToString("\n") }

    fun build(range: StatsRange, all: List<DayStats>, categories: Collection<StatCategory>, goalMl: Int?): Report {
        val records = StatsMath.recordsForRange(all, range)
        val title = when (range) { StatsRange.DAY -> "FROST Aura · Daily report"; StatsRange.WEEK -> "FROST Aura · Weekly report"; StatsRange.MONTH -> "FROST Aura · Monthly report" }
        if (records.isEmpty()) return Report(title, listOf("No data yet. Sync your FROST Aura to see your progress."))
        val lines = mutableListOf<String>()
        lines += "Period: ${records.first().date}" + if (records.size > 1) " → ${records.last().date}" else ""
        val overall = StatsMath.overallAdherence(records, categories)
        lines += "Overall adherence: ${Math.round(overall.rate * 100)}% (${overall.done} of ${overall.due} reminders acknowledged)"
        val h = StatsMath.hydration(all, range, goalMl)
        lines += "Hydration: ${h.total} ml of ${h.periodGoal} ml (${h.percentOfPeriod}%) · goal met ${h.goalMetDays}/${h.series.size} days · streak ${h.streak}"
        lines += ""
        categories.filter { it != StatCategory.WATER }.forEach { c ->
            val st = StatsMath.categoryStat(records, c)
            if (st.due > 0) lines += "${c.label}: ${Math.round(st.rate * 100)}% (${st.done}/${st.due})"
        }
        return Report(title, lines)
    }
}

data class Achievement(val id: String, val title: String, val description: String, val progress: Float, val unlocked: Boolean)

/** Badges are derived on the client from data that already exists — no new Firestore collections. */
object Achievements {
    fun compute(all: List<DayStats>, goalMl: Int?, bestHabitStreak: Int, challenges: List<Challenge>, uid: String?): List<Achievement> {
        val goal = StatsMath.dailyGoal(goalMl, all)
        val hydDays = all.sortedBy { it.date }
        var run = 0; var bestRun = 0
        hydDays.forEach { if (it.hydMl >= goal) { run++; bestRun = maxOf(bestRun, run) } else run = 0 }
        val perfect = all.count { d -> StatCategory.entries.filter { it != StatCategory.WATER }.let { cs -> cs.sumOf { it.ack(d) } > 0 && cs.sumOf { it.miss(d) } == 0 } }
        fun a(id: String, t: String, d: String, value: Int, target: Int) = Achievement(id, t, d, (value.toFloat() / target).coerceIn(0f, 1f), value >= target)
        val joined = challenges.count { it.status != ChallengeStatus.CANCELLED }
        val wins = challenges.count { it.status == ChallengeStatus.COMPLETED && uid != null && it.winnerId == uid }
        return listOf(
            a("first_sip", "First sip", "Log your first water intake", hydDays.count { it.hydMl > 0 }, 1),
            a("goal_getter", "Goal getter", "Reach your daily hydration goal", hydDays.count { it.hydMl >= goal }, 1),
            a("hydration_week", "Hydration hero", "Meet your goal 7 days in a row", bestRun, 7),
            a("perfect_day", "Perfect day", "Acknowledge every reminder in a day", perfect, 1),
            a("streak_7", "One week strong", "Keep a habit streak for 7 days", bestHabitStreak, 7),
            a("streak_21", "Habit formed", "Keep a habit streak for 21 days", bestHabitStreak, 21),
            a("streak_30", "Unstoppable", "Keep a habit streak for 30 days", bestHabitStreak, 30),
            a("challenger", "Challenger", "Join a challenge", joined, 1),
            a("champion", "Champion", "Win a challenge", wins, 1),
        )
    }
}

package com.frostactive.aura.domain.challenge

import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.model.Weekday
import com.frostactive.aura.domain.schedule.SyncDates
import kotlinx.serialization.json.*
import java.time.LocalDate

object ChallengeConstants {
    const val MIN_LEAD_DAYS = 0
    val DURATION_PRESETS = listOf(7, 14, 21, 30)
    const val MIN_CUSTOM_DURATION_DAYS = 1
    const val MAX_DURATION_DAYS = 90
    const val MAX_INVITEES = 10
    const val DEFAULT_TIMEZONE = "Asia/Kolkata"
    val PREDEFINED_HABIT_NAMES = listOf("Hydration", "Medication", "Eye break", "Stretch", "Walk", "Meditation", "Bottle Clean", "Healing", "Pomodoro")
    const val MAX_LABEL = 20
    const val MAX_CUES = 12
}

enum class ChallengeStatus { PENDING, ACTIVE, COMPLETED, CANCELLED;
    companion object { fun of(v: String?) = entries.firstOrNull { it.name.equals(v, true) } ?: PENDING } }
enum class ParticipantStatus { INVITED, ACCEPTED, DECLINED, EXPIRED;
    companion object { fun of(v: String?) = entries.firstOrNull { it.name.equals(v, true) } ?: INVITED } }

data class ChallengeHabitDraft(
    val label: String,
    val times: List<TimeOfDay>,
    val days: List<String>,       // weekday keys; empty = every day
    val displayMs: Long,
)

data class ChallengeHabitSnapshot(
    val habitId: String, val label: String, val times: List<TimeOfDay>, val days: List<String>, val displayMs: Long,
    val textX: Int = 120, val textY: Int = 100, val textSize: Int = 1, val textColor: Int = 65535, val textAlign: Int = 1, val textWidth: Int = 180,
)

/** What the new-challenge wizard submits to the `createChallenge` Cloud Function. */
data class ChallengeDraftSubmission(
    val name: String,
    val habit: ChallengeHabitDraft,
    val startDate: String,
    val endDate: String,
    val durationDays: Int,
    val timezone: String,
    val invitees: List<ChallengeInvitee>,
    val includeCreator: Boolean,
    val deviceEventId: String?,
)

data class ChallengeInvitee(val uid: String, val name: String)

data class Challenge(
    val id: String, val name: String?, val creatorId: String, val creatorName: String, val creatorParticipates: Boolean,
    val habit: ChallengeHabitSnapshot, val startDate: String, val endDate: String, val durationDays: Int, val timezone: String,
    val status: ChallengeStatus, val participantIds: List<String>, val acceptedIds: List<String>,
    val winnerId: String?,
) { val title: String get() = name?.takeIf { it.isNotBlank() } ?: habit.label }

data class Participant(
    val uid: String, val email: String, val displayName: String, val role: String, val status: ParticipantStatus,
    val deviceEventId: String?, val deviceSyncStatus: String,
)

data class Standing(
    val uid: String, val displayName: String, val daysCompleted: Int, val currentStreak: Int, val longestStreak: Int,
    val lastCompletedDay: String?, val lastCompletedAt: Long?, val rank: Int,
)

/** Port of `challengeRules.ts`. */
object ChallengeRules {
    private val ISO = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val HABIT_DAYS = Weekday.entries.map { it.key }.toSet()
    private val PREDEFINED = ChallengeConstants.PREDEFINED_HABIT_NAMES.map { it.lowercase() }.toSet()

    fun isValidIsoDate(v: String): Boolean = ISO.matches(v) && SyncDates.parseIso(v) != null && v.substring(0, 4).toInt() >= 1

    /** A custom, user-named habit (not one of the predefined device habits) may be turned into a challenge. */
    fun isChallengeableName(name: String): Boolean = name.trim().isNotEmpty() && name.trim().lowercase() !in PREDEFINED

    /** End date = the date of the Nth *scheduled* day, counting the start date. Empty days = every day. */
    fun computeEndDate(startDate: String, durationDays: Int, activeDays: List<String> = emptyList()): String {
        require(isValidIsoDate(startDate)) { "Choose a valid challenge start date." }
        require(durationDays in ChallengeConstants.MIN_CUSTOM_DURATION_DAYS..ChallengeConstants.MAX_DURATION_DAYS) {
            "Challenge duration must be between ${ChallengeConstants.MIN_CUSTOM_DURATION_DAYS} and ${ChallengeConstants.MAX_DURATION_DAYS} days."
        }
        require(activeDays.all { it in HABIT_DAYS } && activeDays.toSet().size == activeDays.size) { "Choose valid active days." }
        val selected = if (activeDays.isEmpty()) HABIT_DAYS else activeDays.toSet()
        var end = LocalDate.parse(startDate)
        var scheduled = 0
        while (scheduled < durationDays) {
            if (Weekday.of(end).key in selected) scheduled++
            if (scheduled < durationDays) end = end.plusDays(1)
        }
        return end.toString()
    }

    fun isValidInviteeCount(n: Int) = n in 1..ChallengeConstants.MAX_INVITEES

    fun meetsMinimumLead(startDate: String, serverToday: String): Boolean {
        if (!isValidIsoDate(startDate) || !isValidIsoDate(serverToday)) return false
        return !LocalDate.parse(startDate).isBefore(LocalDate.parse(serverToday).plusDays(ChallengeConstants.MIN_LEAD_DAYS.toLong()))
    }

    fun scheduleError(startDate: String, serverToday: String, times: List<TimeOfDay>, currentMinuteOfDay: Int?): String? {
        if (!isValidIsoDate(startDate)) return "Enter a valid start date with a four-digit year from 0001 to 9999."
        if (!isValidIsoDate(serverToday) || startDate < serverToday) return "Choose today or a future date."
        if (startDate == serverToday && currentMinuteOfDay != null && times.any { it.totalMinutes <= currentMinuteOfDay })
            return "For a challenge starting today, choose a cue time later than the current time."
        return null
    }

    fun isValidDraft(d: ChallengeHabitDraft): Boolean =
        isChallengeableName(d.label) && d.label.trim().length in 1..ChallengeConstants.MAX_LABEL &&
            d.times.size in 1..ChallengeConstants.MAX_CUES &&
            d.times.all { it.hour in 0..23 && it.minute in 0..59 } &&
            d.days.all { it in HABIT_DAYS } && d.days.toSet().size == d.days.size &&
            d.displayMs in 60_000..3_600_000
}

/** Port of `ranking.ts`: standings from check-ins + deterministic ranking. */
object Ranking {
    data class Checkin(val day: String, val completedAt: Long)

    fun calculate(uid: String, name: String, checkins: List<Checkin>, startDate: String, endDate: String, today: String): Standing {
        require(listOf(startDate, endDate, today).all(ChallengeRules::isValidIsoDate) && endDate >= startDate) { "Challenge dates are invalid." }
        val byDay = HashMap<String, Long>()
        checkins.filter { ChallengeRules.isValidIsoDate(it.day) && it.day >= startDate && it.day <= endDate }
            .forEach { c -> val p = byDay[c.day]; if (p == null || c.completedAt < p) byDay[c.day] = c.completedAt }
        val days = byDay.keys.sorted()
        var current = 0
        var cursor = if (today < endDate) today else endDate
        while (cursor >= startDate && byDay.containsKey(cursor)) { current++; cursor = LocalDate.parse(cursor).minusDays(1).toString() }
        var longest = 0; var streak = 0; var prev: String? = null
        days.forEach { d ->
            streak = if (prev != null && LocalDate.parse(prev).plusDays(1).toString() == d) streak + 1 else 1
            longest = maxOf(longest, streak); prev = d
        }
        val last = days.lastOrNull()
        return Standing(uid, name, days.size, current, longest, last, last?.let { byDay[it] }, 0)
    }

    fun rank(rows: List<Standing>): List<Standing> {
        val sorted = rows.sortedWith(
            compareByDescending<Standing> { it.daysCompleted }.thenByDescending { it.longestStreak }
                .thenBy { it.lastCompletedAt ?: Long.MAX_VALUE },
        )
        var rank = 0
        var previous: Standing? = null
        return sorted.mapIndexed { i, row ->
            val same = previous != null && row.daysCompleted == previous!!.daysCompleted &&
                row.longestStreak == previous!!.longestStreak && row.lastCompletedAt == previous!!.lastCompletedAt
            if (!same) rank = i + 1
            row.copy(rank = rank).also { previous = it }
        }
    }
}

/** Port of `challengeDeviceSync.ts`: the schema-6 payload with one custom event per challenge. */
object ChallengeDeviceJson {
    data class Input(val habit: ChallengeHabitSnapshot, val startDate: String, val endDate: String, val deviceEventId: String)

    fun build(inputs: List<Input>): JsonObject {
        require(inputs.isNotEmpty()) { "At least one challenge is required to build device JSON." }
        val ids = inputs.map { it.deviceEventId }
        require(ids.none { it.isBlank() } && ids.toSet().size == ids.size) { "Each challenge must have a unique device event ID." }
        return buildJsonObject {
            put("_meta", buildJsonObject { put("schema_ver", 6); put("device", "FROST") })
            put("reminders", buildJsonObject {
                put("custom", buildJsonObject {
                    put("enabled", true); put("require_ack", true); put("display_ms", 60000)
                    put("events", JsonArray(inputs.map(::event)))
                })
            })
            put("audio", buildJsonObject {})
        }
    }

    private fun event(i: Input) = buildJsonObject {
        val h = i.habit
        put("id", i.deviceEventId); put("label", h.label); put("enabled", true)
        put("start_date", i.startDate); put("end_date", i.endDate); put("display_ms", h.displayMs)
        put("days", JsonArray(h.days.map(::JsonPrimitive)))
        put("times", JsonArray(h.times.map { buildJsonObject { put("h", it.hour); put("m", it.minute) } }))
        put("text_x", h.textX); put("text_y", h.textY); put("text_size", h.textSize)
        put("text_color", h.textColor); put("text_align", h.textAlign); put("text_width", h.textWidth)
    }
}

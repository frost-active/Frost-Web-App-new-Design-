package com.frostactive.aura.domain.schedule

import com.frostactive.aura.domain.music.MusicCatalog
import com.frostactive.aura.domain.music.MusicCategory
import com.frostactive.aura.domain.model.DateWindow
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.model.Weekday
import java.time.LocalDate
import java.time.LocalTime

/**
 * Pure edit operations on the draft schedule — the Android counterpart of the `cfg*` functions in legacy.ts.
 * Habit ids: `water|stretch|eye|walk|meditation|clean|healing|pomodoro|meds:<id>|custom:<id>`.
 */
object ScheduleEdits {
    const val MAX_CUES = 12
    const val MED_MAX_DOSES = 3
    const val MAX_LABEL = 25

    val BUILT_IN_IDS = listOf("water", "meds", "eye", "stretch", "walk", "meditation", "clean", "healing", "pomodoro")

    private fun windowKind(id: String) = WindowKind.entries.firstOrNull { it.habitId == id }

    /** Challenge-managed habits cannot be edited while their challenge is pending or active. */
    fun isLocked(s: DeviceSchedule, id: String): Boolean {
        val c = s.custom.events.firstOrNull { "custom:${it.id}" == id }?.challenge ?: return false
        return !c.isExpired
    }

    // ---- list membership ---------------------------------------------------------------------------

    /** Put a built-in habit on the list and switch it on (`cfgAddTemplate`). */
    fun add(s: DeviceSchedule, id: String): DeviceSchedule {
        val listed = s.copy(habitIds = s.habitIds + id)
        return setEnabled(listed, id, true)
    }

    fun remove(s: DeviceSchedule, id: String): DeviceSchedule {
        if (isLocked(s, id)) return s
        val ids = s.habitIds - id
        return when {
            id.startsWith("meds:") -> s.copy(habitIds = ids, medication = s.medication.copy(medicines = s.medication.medicines.filterNot { "meds:${it.id}" == id }))
            id.startsWith("custom:") -> s.copy(habitIds = ids, custom = s.custom.copy(events = s.custom.events.filterNot { "custom:${it.id}" == id }))
            else -> setEnabled(s.copy(habitIds = ids), id, false)
        }
    }

    fun setEnabled(s: DeviceSchedule, id: String, on: Boolean): DeviceSchedule {
        if (isLocked(s, id)) return s
        windowKind(id)?.let { return s.withWindow(s.window(it).copy(enabled = on)) }
        return when {
            id == "meditation" -> s.copy(meditation = s.meditation.copy(enabled = on))
            id == "clean" -> s.copy(bottleClean = s.bottleClean.copy(enabled = on))
            id == "healing" -> s.copy(healing = s.healing.copy(enabled = on))
            id == "pomodoro" -> s.copy(pomodoro = s.pomodoro.copy(enabled = on))
            id.startsWith("meds:") -> s.copy(medication = s.medication.copy(
                enabled = if (on) true else s.medication.enabled,
                medicines = s.medication.medicines.map { if ("meds:${it.id}" == id) it.copy(enabled = on) else it },
            ))
            id.startsWith("custom:") -> s.copy(custom = s.custom.copy(
                enabled = if (on) true else s.custom.enabled,
                events = s.custom.events.map { if ("custom:${it.id}" == id) it.copy(enabled = on) else it },
            ))
            else -> s
        }
    }

    // ---- cue times ---------------------------------------------------------------------------------

    fun timesOf(s: DeviceSchedule, id: String): List<TimeOfDay> = when {
        windowKind(id) != null -> s.window(windowKind(id)!!).times
        id == "meditation" -> listOf(s.meditation.start)
        id == "clean" -> listOf(s.bottleClean.time)
        id == "healing" -> s.healing.starts
        id == "pomodoro" -> s.pomodoro.starts
        id.startsWith("meds:") -> s.medication.medicines.firstOrNull { "meds:${it.id}" == id }?.doses.orEmpty()
        id.startsWith("custom:") -> s.custom.events.firstOrNull { "custom:${it.id}" == id }?.times.orEmpty()
        else -> emptyList()
    }

    fun maxCues(id: String): Int = when {
        id == "meditation" || id == "clean" -> 1
        id.startsWith("meds:") -> MED_MAX_DOSES
        else -> MAX_CUES
    }

    fun setTimes(s: DeviceSchedule, id: String, times: List<TimeOfDay>): DeviceSchedule {
        if (isLocked(s, id)) return s
        val clean = times.distinct().sortedBy { it.totalMinutes }.take(maxCues(id))
        if (clean.isEmpty()) return s
        windowKind(id)?.let { return s.withWindow(s.window(it).copy(times = clean)) }
        return when {
            id == "meditation" -> s.copy(meditation = s.meditation.copy(start = clean.first()))
            id == "clean" -> s.copy(bottleClean = s.bottleClean.copy(time = clean.first()))
            id == "healing" -> s.copy(healing = s.healing.copy(starts = clean))
            id == "pomodoro" -> s.copy(pomodoro = s.pomodoro.copy(starts = clean))
            id.startsWith("meds:") -> mapMed(s, id) { it.copy(doses = clean) }
            id.startsWith("custom:") -> mapCustom(s, id) { it.copy(times = clean) }
            else -> s
        }
    }

    /** A free slot for a new cue: the first half-hour between 08:00 and 22:00 that is ≥ 30 min from an existing cue. */
    fun gapTime(existing: List<TimeOfDay>): TimeOfDay {
        var m = 9 * 60
        while (m <= 22 * 60) {
            if (existing.none { kotlin.math.abs(it.totalMinutes - m) < 30 }) return TimeOfDay.ofMinutes(m)
            m += 30
        }
        return TimeOfDay.ofMinutes(((existing.maxOfOrNull { it.totalMinutes } ?: 0) + 60))
    }

    fun addCue(s: DeviceSchedule, id: String): DeviceSchedule {
        val cur = timesOf(s, id)
        if (cur.size >= maxCues(id)) return s
        return setTimes(s, id, cur + gapTime(cur))
    }

    fun removeCue(s: DeviceSchedule, id: String, time: TimeOfDay): DeviceSchedule {
        val cur = timesOf(s, id)
        return if (cur.size < 2) s else setTimes(s, id, cur - time)
    }

    fun changeCue(s: DeviceSchedule, id: String, from: TimeOfDay, to: TimeOfDay): DeviceSchedule =
        setTimes(s, id, timesOf(s, id).map { if (it == from) to else it })

    // ---- days / duration / window --------------------------------------------------------------------

    fun daysOf(s: DeviceSchedule, id: String): Set<Weekday> = when {
        windowKind(id) != null -> s.window(windowKind(id)!!).days
        id == "meditation" -> s.meditation.days
        id == "healing" -> s.healing.days
        id == "pomodoro" -> s.pomodoro.days
        id.startsWith("meds:") -> s.medication.medicines.firstOrNull { "meds:${it.id}" == id }?.days ?: Weekday.ALL
        id.startsWith("custom:") -> s.custom.events.firstOrNull { "custom:${it.id}" == id }?.days ?: Weekday.ALL
        else -> Weekday.ALL
    }

    fun toggleDay(s: DeviceSchedule, id: String, day: Weekday): DeviceSchedule {
        if (isLocked(s, id)) return s
        val cur = daysOf(s, id).let { if (it.isEmpty()) Weekday.ALL else it }
        val next = if (day in cur) cur - day else cur + day
        if (next.isEmpty()) return s     // at least one day stays selected
        return setDays(s, id, next)
    }

    fun setDays(s: DeviceSchedule, id: String, days: Set<Weekday>): DeviceSchedule {
        val kind = windowKind(id)
        return when {
            kind != null -> s.withWindow(s.window(kind).copy(days = days))
            id == "meditation" -> s.copy(meditation = s.meditation.copy(days = days))
            id == "healing" -> s.copy(healing = s.healing.copy(days = days))
            id == "pomodoro" -> s.copy(pomodoro = s.pomodoro.copy(days = days))
            id.startsWith("meds:") -> mapMed(s, id) { it.copy(days = days) }
            id.startsWith("custom:") -> mapCustom(s, id) { it.copy(days = days) }
            else -> s
        }.let { rewindowKeepingLength(it, id, s) }
    }

    /** Keeps the habit's streak length (active days) when its active weekdays change. */
    private fun rewindowKeepingLength(next: DeviceSchedule, id: String, before: DeviceSchedule): DeviceSchedule {
        val w = windowOf(before, id) ?: return next
        val len = w.activeDays(daysOf(before, id)).takeIf { it > 0 } ?: return next
        return setWindow(next, id, DateWindow.default(w.start, daysOf(next, id), len))
    }

    fun windowOf(s: DeviceSchedule, id: String): DateWindow? = when {
        windowKind(id) != null -> s.window(windowKind(id)!!).window
        id == "meditation" -> s.meditation.window
        id == "clean" -> s.bottleClean.window
        id == "pomodoro" -> s.pomodoro.window
        id.startsWith("meds:") -> s.medication.medicines.firstOrNull { "meds:${it.id}" == id }?.window
        id.startsWith("custom:") -> s.custom.events.firstOrNull { "custom:${it.id}" == id }?.window
        else -> null
    }

    private fun setWindow(s: DeviceSchedule, id: String, w: DateWindow): DeviceSchedule {
        windowKind(id)?.let { return s.withWindow(s.window(it).copy(window = w)) }
        return when {
            id == "meditation" -> s.copy(meditation = s.meditation.copy(window = w))
            id == "clean" -> s.copy(bottleClean = s.bottleClean.copy(window = w))
            id == "pomodoro" -> s.copy(pomodoro = s.pomodoro.copy(window = w))
            id.startsWith("meds:") -> mapMed(s, id) { it.copy(window = w) }
            id.startsWith("custom:") -> mapCustom(s, id) { it.copy(window = w) }
            else -> s
        }
    }

    /** "Streak length": number of active days the habit runs for, starting from its current window start (or today). */
    fun setStreakDays(s: DeviceSchedule, id: String, days: Int, today: LocalDate): DeviceSchedule {
        if (isLocked(s, id)) return s
        val n = days.coerceIn(DateWindow.MIN_STREAK_DAYS, DateWindow.MAX_STREAK_DAYS)
        val start = windowOf(s, id)?.start ?: today
        return setWindow(s, id, DateWindow.default(start, daysOf(s, id), n))
    }

    fun streakDaysOf(s: DeviceSchedule, id: String): Int =
        windowOf(s, id)?.activeDays(daysOf(s, id))?.takeIf { it > 0 } ?: DateWindow.DEFAULT_STREAK_DAYS

    fun durationMinutesOf(s: DeviceSchedule, id: String): Int = when {
        windowKind(id) != null -> (s.window(windowKind(id)!!).displayMs / 60_000).toInt()
        id == "meditation" -> s.meditation.durationMin.toInt()
        id == "clean" -> (s.bottleClean.displayMs / 60_000).toInt()
        id == "healing" -> s.healing.durationMin
        id == "pomodoro" -> s.pomodoro.sessionMinutes
        id.startsWith("meds:") -> (s.medication.displayMs / 60_000).toInt()
        id.startsWith("custom:") -> ((s.custom.events.firstOrNull { "custom:${it.id}" == id }?.displayMs ?: 60_000) / 60_000).toInt()
        else -> 1
    }

    /** How long a cue stays on the display (1–180 min; meditation / healing: session length 5–180). */
    fun setDurationMinutes(s: DeviceSchedule, id: String, minutes: Int): DeviceSchedule {
        if (isLocked(s, id)) return s
        val ms = minutes.coerceIn(1, 180) * 60_000L
        windowKind(id)?.let { return s.withWindow(s.window(it).copy(displayMs = ms)) }
        return when {
            id == "meditation" -> s.copy(meditation = s.meditation.copy(durationSec = minutes.coerceIn(5, 180) * 60))
            id == "clean" -> s.copy(bottleClean = s.bottleClean.copy(displayMs = ms))
            id == "healing" -> s.copy(healing = s.healing.copy(durationMin = minutes.coerceIn(5, 180)))
            id.startsWith("meds:") -> s.copy(medication = s.medication.copy(displayMs = ms))
            id.startsWith("custom:") -> mapCustom(s, id) { it.copy(displayMs = ms) }
            else -> s
        }
    }

    // ---- labels / medicines / custom -----------------------------------------------------------------

    fun labelOf(s: DeviceSchedule, id: String): String = when {
        id.startsWith("meds:") -> s.medication.medicines.firstOrNull { "meds:${it.id}" == id }?.label.orEmpty()
        id.startsWith("custom:") -> s.custom.events.firstOrNull { "custom:${it.id}" == id }?.label.orEmpty()
        else -> ""
    }

    fun setLabel(s: DeviceSchedule, id: String, label: String): DeviceSchedule {
        if (isLocked(s, id)) return s
        val v = label.take(MAX_LABEL)
        return when {
            id.startsWith("meds:") -> mapMed(s, id) { it.copy(label = v) }
            id.startsWith("custom:") -> mapCustom(s, id) { it.copy(label = v) }
            else -> s
        }
    }

    private fun nextNumberedId(prefix: String, existing: List<String>): String {
        val max = existing.mapNotNull { Regex("(\\d+)$").find(it)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0
        return "%s_%03d".format(prefix, max + 1)
    }

    fun addMedicine(s: DeviceSchedule, today: LocalDate): Pair<DeviceSchedule, String> {
        val id = nextNumberedId("med", s.medication.medicines.map { it.id })
        var start = 9 * 60
        val taken = s.medication.medicines.flatMap { it.doses }
        while (taken.any { kotlin.math.abs(it.totalMinutes - start) < 24 } && start < 22 * 60) start += 60
        val med = Medicine(id, "Take Pill", true, today, Weekday.ALL, listOf(TimeOfDay.ofMinutes(start)),
            DateWindow(today, LocalDate.of(today.year, 12, 31).let { if (it.isBefore(today)) today.plusDays(1) else it }))
        val next = s.copy(
            medication = s.medication.copy(enabled = true, medicines = s.medication.medicines + med),
            habitIds = s.habitIds + "meds:$id",
        )
        return next to "meds:$id"
    }

    fun addCustom(s: DeviceSchedule, now: LocalTime): Pair<DeviceSchedule, String> {
        val id = nextNumberedId("custom", s.custom.events.map { it.id })
        val n = s.custom.events.count { Regex("^Custom( \\d+)?$").matches(it.label) }
        val name = if (n > 0) "Custom ${n + 1}" else "Custom"
        val at = TimeOfDay.ofMinutes(minOf(23 * 60 + 30, (now.hour + 1) * 60))
        val ev = CustomHabit(id, name, true, listOf(at))
        val next = s.copy(custom = s.custom.copy(enabled = true, events = s.custom.events + ev), habitIds = s.habitIds + "custom:$id")
        return next to "custom:$id"
    }

    fun setCustomOneOff(s: DeviceSchedule, id: String, oneOff: Boolean, date: LocalDate): DeviceSchedule = mapCustom(s, id) {
        if (oneOff) it.copy(type = CustomType.ABSOLUTE, date = it.date ?: date, days = emptySet(), window = null)
        else it.copy(type = CustomType.RECURRING, date = null, days = Weekday.ALL, window = null)
    }

    fun setCustomDate(s: DeviceSchedule, id: String, date: LocalDate): DeviceSchedule = mapCustom(s, id) { it.copy(date = date) }

    fun setMedicineStart(s: DeviceSchedule, id: String, date: LocalDate): DeviceSchedule = mapMed(s, id) {
        val len = it.window?.activeDays(it.days)?.takeIf { n -> n > 0 } ?: DateWindow.DEFAULT_STREAK_DAYS
        it.copy(start = date, window = DateWindow.default(date, it.days, len))
    }

    private fun mapMed(s: DeviceSchedule, id: String, f: (Medicine) -> Medicine) =
        s.copy(medication = s.medication.copy(medicines = s.medication.medicines.map { if ("meds:${it.id}" == id) f(it) else it }))

    private fun mapCustom(s: DeviceSchedule, id: String, f: (CustomHabit) -> CustomHabit) =
        s.copy(custom = s.custom.copy(events = s.custom.events.map { if ("custom:${it.id}" == id) f(it) else it }))

    // ---- habit specifics ------------------------------------------------------------------------------

    /** Hydration goal in 100 ml steps, 0–6000 (web `cfgSetWaterGoal`). */
    fun setGoal(s: DeviceSchedule, ml: Int): DeviceSchedule = s.copy(goalMl = (Math.round(ml / 100.0) * 100).toInt().coerceIn(0, 6000))

    fun setPomodoro(s: DeviceSchedule, focus: Int? = null, brk: Int? = null, cycles: Int? = null): DeviceSchedule = s.copy(
        pomodoro = s.pomodoro.copy(
            focusMin = (focus ?: s.pomodoro.focusMin).coerceIn(5, 60),
            breakMin = (brk ?: s.pomodoro.breakMin).coerceIn(5, 30),
            cycles = (cycles ?: s.pomodoro.cycles).coerceIn(1, 8),
        ),
    )

    /** Device music selection for one audio slot (`cfgGetMusicTracks` / `cfgSetMusicTracks`). */
    fun musicTracksOf(s: DeviceSchedule, category: MusicCategory): List<Int> = when (category) {
        MusicCategory.POMODORO -> s.pomodoro.tracks
        MusicCategory.MEDITATION -> s.audio.meditationTracks
        MusicCategory.HEALING -> s.healing.tracks
    }

    fun setMusicTracks(s: DeviceSchedule, category: MusicCategory, ids: List<Int>): DeviceSchedule {
        val clean = MusicCatalog.normalizeSelection(ids)
        return when (category) {
            MusicCategory.POMODORO -> s.copy(pomodoro = s.pomodoro.copy(tracks = clean))
            MusicCategory.MEDITATION -> s.copy(audio = s.audio.copy(meditationTracks = clean))
            MusicCategory.HEALING -> s.copy(healing = s.healing.copy(tracks = clean))
        }
    }

    fun setBottleInterval(s: DeviceSchedule, days: Int): DeviceSchedule = s.copy(bottleClean = s.bottleClean.copy(intervalDays = maxOf(1, days)))
}

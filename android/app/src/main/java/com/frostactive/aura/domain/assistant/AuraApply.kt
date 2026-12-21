package com.frostactive.aura.domain.assistant

import com.frostactive.aura.domain.model.DateWindow
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.model.Weekday
import com.frostactive.aura.domain.schedule.CustomType
import com.frostactive.aura.domain.schedule.DeviceSchedule
import com.frostactive.aura.domain.schedule.ScheduleEdits
import com.frostactive.aura.domain.schedule.SyncedConfigParser
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate
import java.time.LocalTime

/**
 * Lands an Aura answer in the draft schedule — the Android counterpart of `cfgApplyAiSchedule` /
 * `cfgApplyAiHabit` in legacy.ts and `MyDayStore.applyAiSchedule` / `applyAiHabit` in store.ts.
 *
 * Built-in categories are copied whole from the returned configuration; custom habits are matched
 * by label and created when new. Every touched habit is put on the "Your habits" list. Nothing is sent
 * to the device: the user reviews the change and syncs it, as on the web.
 */
object AuraApply {

    /** [partial] is true when part of the answer could not be applied. */
    data class Outcome(val schedule: DeviceSchedule, val habitIds: List<String>, val partial: Boolean = false)

    /** Returns null when nothing could be applied (the web shows "Aura could not apply that habit schedule"). */
    fun apply(draft: DeviceSchedule, result: AuraResult.Scheduled, today: LocalDate, now: LocalTime): Outcome? {
        var s = draft
        val ids = mutableListOf<String>()
        var failed = false

        val preset = result.changedCategories.filter { it != "custom" }
        if (preset.isNotEmpty()) {
            val applied = applySchedule(s, result, preset, today)
            if (applied == null) failed = true else { s = applied.schedule; ids += applied.habitIds }
        }
        if ("custom" in result.changedCategories) {
            for (habit in result.changes.changed) {
                val r = applyHabit(s, habit, today, now)
                if (r == null) failed = true else { s = r.first; ids += r.second }
            }
        }
        if (ids.isEmpty()) return null
        return Outcome(s, ids.distinct(), failed)
    }

    private fun applySchedule(draft: DeviceSchedule, result: AuraResult.Scheduled, categories: List<String>, today: LocalDate): Outcome? {
        val model = try { SyncedConfigParser.parse(result.configuration).schedule } catch (e: Exception) { return null }
        var s = draft
        val ids = mutableListOf<String>()
        for (key in categories) when (key) {
            "water" -> { s = s.copy(hydration = model.hydration); ids += "water" }
            "eye" -> { s = s.copy(eye = model.eye); ids += "eye" }
            "stretch" -> { s = s.copy(stretch = model.stretch); ids += "stretch" }
            "walk" -> { s = s.copy(walk = model.walk); ids += "walk" }
            "meditation" -> { s = s.copy(meditation = model.meditation); ids += "meditation" }
            "meds" -> {
                // the whole medication block is replaced, so drop list entries for medicines that are gone
                val medIds = model.medication.medicines.map { "meds:${it.id}" }
                s = s.copy(medication = model.medication, habitIds = s.habitIds.filterNot { it.startsWith("meds:") && it !in medIds }.toCollection(LinkedHashSet()))
                ids += medIds
            }
            "clean" -> { s = s.copy(bottleClean = model.bottleClean); ids += "clean" }
            // music choices stay as the user picked them
            "healing" -> { s = s.copy(healing = model.healing.copy(tracks = s.healing.tracks)); ids += "healing" }
            "pomodoro" -> {
                // cycles only travel in ui_meta, which Aura never sees, so keep ours unless the answer names them
                val namesCycles = (result.configuration["pomodoro"] as? JsonObject)?.containsKey("cycles") == true
                s = s.copy(pomodoro = model.pomodoro.copy(tracks = s.pomodoro.tracks, cycles = if (namesCycles) model.pomodoro.cycles else s.pomodoro.cycles))
                ids += "pomodoro"
            }
        }
        if (ids.isEmpty()) return null
        s = s.copy(habitIds = s.habitIds + ids)
        result.requestedStreakDays?.let { n -> ids.forEach { id -> s = ScheduleEdits.setStreakDays(s, id, n, today) } }
        return Outcome(s, ids)
    }

    private fun applyHabit(draft: DeviceSchedule, habit: AiHabit, today: LocalDate, now: LocalTime): Pair<DeviceSchedule, String>? {
        val label = habit.label.trim().take(ScheduleEdits.MAX_LABEL)
        val times = habit.times.filter { it.h in 0..23 && it.m in 0..59 }.take(ScheduleEdits.MAX_CUES)
            .map { TimeOfDay(it.h, it.m) }.distinct().sorted()
        if (label.isEmpty() || times.isEmpty()) return null

        var s = draft
        val existing = s.custom.events.firstOrNull { it.challenge?.isDeviceEvent != true && it.label.trim().equals(label, ignoreCase = true) }
        val id = if (existing != null) "custom:${existing.id}" else ScheduleEdits.addCustom(s, now).let { (next, newId) -> s = next; newId }
        if (ScheduleEdits.isLocked(s, id)) return null

        val days = habit.days.mapNotNull { Weekday.fromKey(it) }.toSet().ifEmpty { Weekday.ALL }
        val streak = habit.streakDays.coerceIn(DateWindow.MIN_STREAK_DAYS, DateWindow.MAX_STREAK_DAYS)
        val start = AuraText.parseDate(habit.startDate) ?: today
        val window = DateWindow(start, DateWindow.streakEnd(start, streak, days))
        s = s.copy(
            custom = s.custom.copy(enabled = true, events = s.custom.events.map { ev ->
                if ("custom:${ev.id}" != id) ev
                else ev.copy(label = label, times = times, days = days, enabled = habit.enabled, type = CustomType.RECURRING, date = null, window = window)
            }),
            habitIds = s.habitIds + id,
        )
        return s to id
    }
}

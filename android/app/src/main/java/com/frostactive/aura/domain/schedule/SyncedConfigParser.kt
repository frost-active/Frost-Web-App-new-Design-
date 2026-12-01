package com.frostactive.aura.domain.schedule

import com.frostactive.aura.domain.model.DateWindow
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.model.Weekday
import kotlinx.serialization.json.*
import java.time.LocalDate
import kotlin.math.roundToInt

class UnsupportedConfigException(message: String) : Exception(message)

data class SyncedModel(
    val schedule: DeviceSchedule,
    /** habits on the "Your habits" list when this was synced (parked ones included) */
    val habitIds: List<String>,
    /** streak length (active days inside the validity window) per habit id */
    val streakDays: Map<String, Int>,
)

/**
 * Reads back the saved `configs/current.config` document into the typed schedule.
 * Handles the current shape, saves made before `ui_meta`, and the older flat shape — port of `syncedConfig.ts`.
 * Anything missing or malformed falls back to the factory default so one bad value cannot block the rest.
 */
object SyncedConfigParser {
    private val HH_MM = Regex("^(\\d{1,2}):(\\d{2})$")

    fun parse(doc: JsonElement?): SyncedModel {
        val unsupported = "The saved configuration is not in a format this version understands."
        val root = doc.obj ?: throw UnsupportedConfigException(unsupported)
        val reminders = root["reminders"].obj ?: throw UnsupportedConfigException(unsupported)
        val ui = root["ui_meta"].obj?.takeIf { it["v"].numOrNull() == 1.0 }
        val modern = reminders["bottle_clean"].obj != null
        val out = Collected()
        val base = DeviceSchedule.factoryDefault()

        val hydration = readWindow(base.hydration, reminders["hydration"], modern, out)
        val stretch = readWindow(base.stretch, reminders["stretch"], modern, out)
        val eye = readWindow(base.eye, reminders["eye"], modern, out)
        val walk = readWindow(base.walk, reminders["walk"], modern, out)
        val meditation = readMeditation(base.meditation, reminders["meditation"], modern, out)
        val medication = readMedication(base.medication, reminders["medication"], modern, out)
        val custom = readCustom(base.custom, reminders["custom"], ui, modern, out)
        val bottle = readBottleClean(base.bottleClean, if (modern) reminders["bottle_clean"] else root["bottle_clean"], modern, out)
        val audioResult = readAudio(base, root["audio"], ui)
        val pomodoro = readPomodoro(base.pomodoro.copy(tracks = audioResult.pomodoroTracks), root["pomodoro"], ui, modern, out)

        val goal = ui?.get("goal_ml").numOrNull() ?: reminders["hydration"].obj?.get("goal_ml").numOrNull()
        val schedule = base.copy(
            hydration = hydration, stretch = stretch, eye = eye, walk = walk,
            meditation = meditation, medication = medication, custom = custom, bottleClean = bottle,
            healing = audioResult.healing, pomodoro = pomodoro,
            audio = audioResult.audio,
            goalMl = goal?.roundToInt()?.coerceIn(0, 6000) ?: base.goalMl,
        )
        val listed = ui?.get("habits")?.let { h -> (h as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } }
        val ids = listed ?: inferHabitIds(schedule, root, reminders, modern)
        return SyncedModel(schedule.copy(habitIds = ids.toCollection(LinkedHashSet())), ids, out.streakDays)
    }

    // ---- shared helpers --------------------------------------------------------

    private class Collected { val streakDays = LinkedHashMap<String, Int>() }

    private fun dayList(v: JsonElement?, whenEmpty: Set<Weekday> = Weekday.ALL): Set<Weekday> {
        val days = v.list.mapNotNull { Weekday.fromKey(it.text()) }
        return if (days.isEmpty()) whenEmpty else days.toSet()
    }

    private fun timeOf(v: JsonElement?): TimeOfDay? {
        val o = v.obj ?: return null
        val h = o["h"].numOrNull() ?: return null
        val m = o["m"].numOrNull() ?: return null
        if (h < 0 || h > 24 || m < 0 || m > 60) return null
        return TimeOfDay.ofMinutes((h * 60 + m).roundToInt())
    }

    /** "HH:MM" -> minutes, tolerating an end time past midnight ("24:30") */
    private fun clockMinutes(v: JsonElement?): Int? {
        val m = HH_MM.matchEntire(v.text("")) ?: return null
        val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt()
        return if (h > 47 || mi > 59) null else h * 60 + mi
    }

    private fun isoDate(v: JsonElement?): LocalDate? = SyncDates.parseIso((v as? JsonPrimitive)?.takeIf { it.isString }?.content)

    /** remember a habit's validity window and the streak length it implies */
    private fun keepWindow(out: Collected, id: String, start: JsonElement?, end: JsonElement?, days: Set<Weekday>): DateWindow? {
        val from = isoDate(start) ?: return null
        val to = isoDate(end) ?: return null
        if (to.isBefore(from)) return null
        val w = DateWindow(from, to)
        val length = w.activeDays(days)
        if (length > 0) out.streakDays[id] = length.coerceIn(DateWindow.MIN_STREAK_DAYS, DateWindow.MAX_STREAK_DAYS)
        return w
    }

    private fun textStyle(o: JsonObject, defaultY: Int) = TextStyle(
        x = o["text_x"].num(120.0).toInt(), y = o["text_y"].num(defaultY.toDouble()).toInt(),
        size = o["text_size"].num(1.0).toInt(), color = o["text_color"].num(65535.0).toInt(),
        align = o["text_align"].num(1.0).toInt(), width = o["text_width"].num(180.0).toInt(),
    )

    // ---- hydration / eye / stretch / walk ---------------------------------------

    private fun readWindow(base: WindowHabit, node: JsonElement?, modern: Boolean, out: Collected): WindowHabit {
        val n = node.obj ?: return base
        val days = dayList(n["days"])
        val times: List<TimeOfDay> = if (n["mode"].text() == "interval") {
            // an older save that still held the repeating window rather than the cue times
            val startH = n["start_hour"].num(10.0); val startM = n["start_min"].num(0.0)
            val endH = n["end_hour"].num(19.0); val endM = n["end_min"].num(0.0)
            val stepMin = n["interval_ms"].num(3_600_000.0) / 60_000.0
            materialise(startH * 60 + startM, endH * 60 + endM, stepMin)
        } else {
            n["abs"].obj?.get("times").list.mapNotNull(::timeOf)
        }
        val w = if (modern) keepWindow(out, base.kind.habitId, n["start_date"], n["end_date"], days) else null
        return base.copy(
            enabled = n["enabled"].flag(base.enabled),
            displayMs = n["display_ms"].positive(base.displayMs.toDouble()).toLong(),
            days = days, times = times, window = w,
        )
    }

    private fun materialise(startMin: Double, endMin: Double, stepMin: Double): List<TimeOfDay> {
        if (stepMin <= 0 || endMin < startMin) return emptyList()
        val out = mutableListOf<TimeOfDay>()
        var m = startMin; var guard = 0
        while (m <= endMin + 1e-7 && guard++ < 500) { out += TimeOfDay.ofMinutes(m.roundToInt()); m += stepMin }
        return out
    }

    // ---- meditation ---------------------------------------------------------------

    private fun readMeditation(base: MeditationHabit, node: JsonElement?, modern: Boolean, out: Collected): MeditationHabit {
        val n = node.obj ?: return base
        val days = dayList(n["days"])
        val slot = n["times"].list.firstOrNull().obj
        val start = timeOf(slot?.get("start"))
        val end = timeOf(slot?.get("end"))
        var begin = base.start
        if (start != null) begin = start
        else if (n["sh"].numOrNull() != null) {
            begin = TimeOfDay(n["sh"].num(7.0).toInt().coerceIn(0, 23), n["sm"].num(0.0).roundToInt().coerceIn(0, 59))
        }
        var seconds = if (n["display_ms"] != null) n["display_ms"].num(Double.NaN) / 1000 else n["display_sec"].num(Double.NaN)
        if (!(seconds > 0) && start != null && end != null) {
            seconds = ((((end.totalMinutes) - (start.totalMinutes)) + 1440) % 1440) * 60.0
        }
        val w = if (modern) keepWindow(out, "meditation", n["start_date"], n["end_date"], days) else null
        return base.copy(
            enabled = n["enabled"].flag(base.enabled), days = days, start = begin,
            durationSec = if (seconds > 0) seconds.roundToInt() else base.durationSec, window = w,
        )
    }

    // ---- medication ---------------------------------------------------------------

    private fun readMedication(base: MedicationSettings, node: JsonElement?, modern: Boolean, out: Collected): MedicationSettings {
        val n = node.obj ?: return base
        val settings = base.copy(
            enabled = n["enabled"].flag(base.enabled),
            snoozeMin = n["snooze_min"].positive(base.snoozeMin.toDouble()).toInt(),
            displayMs = n["display_ms"].positive(base.displayMs.toDouble()).toLong(),
        )
        val arr = n["medicines"] as? JsonArray ?: return settings
        val meds = arr.mapIndexedNotNull { index, item ->
            val o = item.obj ?: return@mapIndexedNotNull null
            val doses = o["doses"].list.mapNotNull(::timeOf)
            if (doses.isEmpty()) return@mapIndexedNotNull null
            val id = o["id"].text().ifEmpty { "med_%02d".format(index + 1) }
            val days = dayList(o["days"])
            val w = if (modern) keepWindow(out, "meds:$id", o["start"], o["end"], days) else null
            Medicine(
                id = id, label = o["label"].text(), enabled = o["enabled"].let { (it as? JsonPrimitive)?.booleanOrNull != false },
                start = isoDate(o["start"]), days = days, doses = doses, window = w, style = textStyle(o, 135),
            )
        }
        return settings.copy(medicines = meds)
    }

    // ---- custom habits ------------------------------------------------------------

    private fun readCustom(base: CustomSettings, node: JsonElement?, ui: JsonObject?, modern: Boolean, out: Collected): CustomSettings {
        val n = node.obj ?: return base
        val settings = base.copy(enabled = n["enabled"].flag(base.enabled))
        val arr = n["events"] as? JsonArray ?: return settings
        val kinds = HashMap<String, JsonObject>()
        ui?.get("custom").list.forEach { e -> e.obj?.let { o -> o["id"].text().takeIf { it.isNotEmpty() }?.let { kinds[it] = o } } }
        val events = arr.mapIndexedNotNull { index, item ->
            val o = item.obj ?: return@mapIndexedNotNull null
            val id = o["id"].text().ifEmpty { "custom_%02d".format(index + 1) }
            var times = o["times"].list.mapNotNull(::timeOf)
            if (times.isEmpty()) times = listOf(timeOf(buildJsonObject { put("h", o["h"] ?: JsonNull); put("m", o["m"] ?: JsonNull) }) ?: TimeOfDay(0, 0))
            val from = isoDate(o["start_date"]); val to = isoDate(o["end_date"])
            val kind = kinds[id]
            val typeText = kind?.get("type").text().takeIf { it == "absolute" || it == "recurring" }
                ?: o["type"].text().takeIf { it == "absolute" || it == "recurring" }
                ?: if (from != null && to != null && from == to) "absolute" else "recurring"
            val absolute = typeText == "absolute"
            val date = if (absolute) isoDate(kind?.get("date")) ?: isoDate(o["date"]) ?: from else null
            val days = if (absolute) emptySet() else dayList(o["days"])
            val w = if (modern && !absolute) keepWindow(out, "custom:$id", o["start_date"], o["end_date"], days) else null
            val link = kind?.get("challengeId").text().takeIf { it.isNotEmpty() }?.let { cid ->
                ChallengeLink(
                    cid, kind?.get("challengeRole").text().takeIf { it == "source" || it == "device" },
                    kind?.get("challengeStatus").text().takeIf { it in setOf("pending", "active", "completed", "cancelled") },
                    isoDate(kind?.get("startDate")), isoDate(kind?.get("endDate")),
                )
            }
            CustomHabit(
                id = id, label = o["label"].text(), enabled = (o["enabled"] as? JsonPrimitive)?.booleanOrNull != false,
                times = times, displayMs = (o["display_ms"] ?: o["show_ms"]).positive(60_000.0).toLong(),
                type = if (absolute) CustomType.ABSOLUTE else CustomType.RECURRING,
                date = date, days = days, window = w, style = textStyle(o, 100), challenge = link,
                modePairId = o["mode_pair_id"].text().takeIf { it.isNotEmpty() },
            )
        }
        return settings.copy(events = events)
    }

    // ---- bottle clean -------------------------------------------------------------

    private fun readBottleClean(base: BottleClean, node: JsonElement?, modern: Boolean, out: Collected): BottleClean {
        val n = node.obj ?: return base
        val t = timeOf(n["time"]) ?: if (n["hour"] != null) timeOf(buildJsonObject { put("h", n["hour"]!!); put("m", n["minute"] ?: JsonNull) }) else null
        val w = if (modern) keepWindow(out, "clean", n["start_date"], n["end_date"], Weekday.ALL) else null
        return base.copy(
            enabled = n["enabled"].flag(base.enabled),
            intervalDays = maxOf(1, n["interval_days"].num(base.intervalDays.toDouble()).roundToInt()),
            displayMs = n["display_ms"].positive(base.displayMs.toDouble()).toLong(),
            time = t ?: base.time, window = w,
        )
    }

    // ---- audio + healing ----------------------------------------------------------

    private class AudioResult(val audio: AudioSettings, val healing: Healing, val pomodoroTracks: List<Int>)

    private fun readAudio(base: DeviceSchedule, node: JsonElement?, ui: JsonObject?): AudioResult {
        val a = node.obj ?: JsonObject(emptyMap())
        val uiSel = ui?.get("music_tracks").obj
        fun tracksOf(key: String): List<Int> {
            val section = a[key].obj ?: return emptyList()
            val tracks = section["tracks"].list.mapNotNull { it.numOrNull()?.takeIf { d -> d >= 0 && d == Math.floor(d) }?.toInt() }
            val saved = uiSel?.get(key)
            return when {
                saved is JsonArray -> saved.mapNotNull { it.numOrNull()?.takeIf { d -> d >= 0 && d == Math.floor(d) }?.toInt() }
                ui?.get("music_tracks_configured").flag(false) -> tracks
                else -> if (tracks.size == 1 && (tracks[0] == 45 || tracks[0] == 46)) emptyList() else tracks
            }
        }
        val pomoTracks = tracksOf("pomodoro")
        val medTracks = tracksOf("meditation")
        val healTracks = tracksOf("healing")
        val healNode = a["healing"].obj
        val sessions = a["healing_schedules"].list.mapNotNull { s ->
            val o = s.obj ?: return@mapNotNull null
            val st = clockMinutes(o["start_time"]); val en = clockMinutes(o["end_time"])
            if (st == null || en == null) null else Triple(st, en, dayList(o["days"]))
        }
        var healing = base.healing.copy(
            enabled = healNode?.get("enabled").flag(base.healing.enabled),
            requireDock = healNode?.get("require_dock").flag(base.healing.requireDock),
            tracks = healTracks,
        )
        if (sessions.isNotEmpty()) {
            val dur = (((sessions[0].second - sessions[0].first) % 1440) + 1440) % 1440
            healing = healing.copy(
                starts = sessions.map { TimeOfDay.ofMinutes(it.first) },
                durationMin = if (dur > 0) dur else base.healing.durationMin,
                days = sessions[0].third,
            )
        }
        val audio = base.audio.copy(
            volume = a["volume"].num(base.audio.volume.toDouble()).toInt(),
            pomodoroEnabled = a["pomodoro"].obj?.get("enabled").flag(base.audio.pomodoroEnabled),
            meditationEnabled = a["meditation"].obj?.get("enabled").flag(base.audio.meditationEnabled),
            meditationTracks = medTracks,
        )
        return AudioResult(audio, healing, pomoTracks)
    }

    // ---- pomodoro -----------------------------------------------------------------

    private fun readPomodoro(base: Pomodoro, node: JsonElement?, ui: JsonObject?, modern: Boolean, out: Collected): Pomodoro {
        val n = node.obj ?: return base
        val focus = n["focus_min"].num(base.focusMin.toDouble()).roundToInt().coerceIn(5, 60)
        val brk = n["break_min"].num(base.breakMin.toDouble()).roundToInt().coerceIn(5, 30)
        val cycles = (ui?.get("pomodoro").obj?.get("cycles") ?: n["cycles"]).num(base.cycles.toDouble()).roundToInt().coerceIn(1, 8)
        val days = dayList(n["days"])
        fun counter(key: String, b: CounterStyle): CounterStyle {
            val o = n[key].obj ?: return b
            return CounterStyle(
                o["x"].num(b.x.toDouble()).toInt(), o["y"].num(b.y.toDouble()).toInt(), o["text_size"].num(b.textSize.toDouble()).toInt(),
                o["text_color"].num(b.textColor.toDouble()).toInt(), o["text_align"].num(b.textAlign.toDouble()).toInt(),
            )
        }
        val starts = n["laps"].list.mapNotNull { lap ->
            val o = lap.obj ?: return@mapNotNull null
            timeOf(o["start"]) ?: if (o["sh"] != null) timeOf(buildJsonObject { put("h", o["sh"]!!); put("m", o["sm"] ?: JsonNull) }) else null
        }
        val w = if (modern) keepWindow(out, "pomodoro", n["start_date"], n["end_date"], days) else null
        return base.copy(
            enabled = n["enabled"].flag(base.enabled), focusMin = focus, breakMin = brk, cycles = cycles, days = days,
            starts = starts.ifEmpty { base.starts }, window = w,
            focusCounter = counter("focus_counter", base.focusCounter), breakCounter = counter("break_counter", base.breakCounter),
        )
    }

    // ---- habit list inference (saves without ui_meta) -----------------------------

    private fun inferHabitIds(s: DeviceSchedule, doc: JsonObject, reminders: JsonObject, modern: Boolean): List<String> {
        val ids = mutableListOf<String>()
        WindowKind.entries.forEach { k -> if (reminders[k.jsonKey].obj != null && s.window(k).enabled) ids += k.habitId }
        if (reminders["meditation"].obj != null && s.meditation.enabled) ids += "meditation"
        if ((if (modern) reminders["bottle_clean"] else doc["bottle_clean"]).obj != null && s.bottleClean.enabled) ids += "clean"
        if (doc["audio"].obj != null && s.healing.enabled) ids += "healing"
        if (doc["pomodoro"].obj != null && s.pomodoro.enabled) ids += "pomodoro"
        if (reminders["medication"].obj != null) s.medication.medicines.forEach { ids += "meds:${it.id}" }
        if (reminders["custom"].obj != null) s.custom.events.forEach { ids += "custom:${it.id}" }
        return ids
    }
}

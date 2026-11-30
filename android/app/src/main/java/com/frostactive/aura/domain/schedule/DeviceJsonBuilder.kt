package com.frostactive.aura.domain.schedule

import com.frostactive.aura.domain.model.DateWindow
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.model.Weekday
import kotlinx.serialization.json.*
import java.time.LocalDate
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Builds the **schema_ver 6** device JSON exactly like `toDeviceJSON()` in the web app (legacy.ts),
 * key order included. `includeUiMeta = true` produces the cloud copy that additionally carries `ui_meta`.
 *
 * NOTE (parity): the web app writes `cycles: 1` in every Pomodoro lap because its lap objects never carry a
 * `cycles` field. We keep that byte-for-byte; see [POMODORO_LAP_CYCLES_ON_WIRE].
 */
object DeviceJsonBuilder {
    /** Value the web exporter sends for `laps[].cycles`. Do not change without the firmware owner's sign-off. */
    const val POMODORO_LAP_CYCLES_ON_WIRE = 1
    const val DEFAULT_MUSIC_TRACK = 46
    const val SCHEMA_VERSION = 6

    fun build(schedule: DeviceSchedule, today: LocalDate, includeUiMeta: Boolean = false): JsonObject = buildJsonObject {
        put("_meta", buildJsonObject { put("schema_ver", SCHEMA_VERSION); put("device", "FROST") })
        put("reminders", buildJsonObject {
            put(WindowKind.HYDRATION.jsonKey, windowNode(schedule, schedule.hydration, today))
            put(WindowKind.STRETCH.jsonKey, windowNode(schedule, schedule.stretch, today))
            put(WindowKind.EYE.jsonKey, windowNode(schedule, schedule.eye, today))
            put(WindowKind.WALK.jsonKey, windowNode(schedule, schedule.walk, today))
            put("bottle_clean", bottleClean(schedule, today))
            put("meditation", meditation(schedule, today))
            put("medication", medication(schedule, today))
            put("custom", custom(schedule, today, includeUiMeta).first)
        })
        put("audio", audio(schedule))
        put("pomodoro", pomodoro(schedule, today))
        if (includeUiMeta) put("ui_meta", uiMeta(schedule, today))
    }

    // ---- helpers ----------------------------------------------------------------

    /** `[]` means "every day"; specific days only when fewer than 7 are chosen (Mon→Sun order). */
    internal fun daysOrAll(days: Set<Weekday>): JsonArray =
        if (days.isEmpty() || days.size >= 7) JsonArray(emptyList())
        else JsonArray(Weekday.entries.filter { it in days }.map { JsonPrimitive(it.key) })

    private fun timeObj(t: TimeOfDay) = buildJsonObject { put("h", t.hour); put("m", t.minute) }
    private fun iso(d: LocalDate) = d.toString()

    private fun windowOr(w: DateWindow?, days: Set<Weekday>, today: LocalDate, start: LocalDate = today): DateWindow =
        w ?: DateWindow.default(start, days)

    private fun JsonObjectBuilder.putWindow(w: DateWindow) {
        put("start_date", iso(w.start)); put("end_date", iso(w.end))
    }

    private fun windowNode(s: DeviceSchedule, h: WindowHabit, today: LocalDate): JsonObject {
        // de-duplicate + sort cue times (winNode)
        val times = h.times.distinct().sortedBy { it.totalMinutes }
        val w = windowOr(h.window, h.days, today)
        return buildJsonObject {
            put("enabled", s.isListed(h.kind.habitId) && h.enabled)
            putWindow(w)
            put("days", daysOrAll(h.days))
            put("abs", buildJsonObject { put("times", JsonArray(times.map(::timeObj))) })
            put("display_ms", h.displayMs)
            put("require_ack", true)
        }
    }

    private fun meditation(s: DeviceSchedule, today: LocalDate): JsonObject {
        val m = s.meditation
        val mh = m.start.hour + m.start.minute / 60.0
        val me = mh + m.durationMin / 60.0
        val w = windowOr(m.window, m.days, today)
        return buildJsonObject {
            put("enabled", s.isListed("meditation") && m.enabled)
            putWindow(w)
            put("days", daysOrAll(m.days))
            put("times", JsonArray(listOf(buildJsonObject {
                put("start", buildJsonObject { put("h", floor(mh).toInt()); put("m", jsRound((mh % 1.0) * 60)) })
                put("end", buildJsonObject { put("h", floor(me).toInt() % 24); put("m", jsRound((me % 1.0) * 60)) })
            })))
            put("display_ms", jsRound(m.durationMin * 60000.0).toLong())
            put("require_ack", true)
        }
    }

    private fun medication(s: DeviceSchedule, today: LocalDate): JsonObject {
        val med = s.medication
        val medicines = med.medicines.mapIndexedNotNull { idx, m ->
            if (!s.isListed("meds:${m.id}")) return@mapIndexedNotNull null
            if (m.doses.isEmpty()) return@mapIndexedNotNull null
            val doses = m.doses.sortedBy { it.totalMinutes }
            val start = m.start ?: today
            val w = m.window?.let { DateWindow(start, it.end) } ?: DateWindow.default(start, m.days)
            buildJsonObject {
                put("id", m.id.ifBlank { "med_%03d".format(idx + 1) })
                put("label", m.label.ifBlank { "Take Pill" })
                put("enabled", m.enabled)
                put("start", iso(start)); put("end", iso(w.end))
                put("days", daysOrAll(m.days))
                putStyle(m.style)
                put("doses", JsonArray(doses.map(::timeObj)))
            }
        }
        return buildJsonObject {
            put("enabled", med.enabled)
            put("require_ack", true)
            put("snooze_min", med.snoozeMin)
            put("display_ms", med.displayMs)
            put("medicines", JsonArray(medicines))
        }
    }

    private fun JsonObjectBuilder.putStyle(st: TextStyle) {
        put("text_x", st.x); put("text_y", st.y); put("text_size", st.size)
        put("text_color", st.color); put("text_align", st.align); put("text_width", st.width)
    }

    /** returns the `custom` node and the `ui_meta.custom` entries */
    private fun custom(s: DeviceSchedule, today: LocalDate, includeUiMeta: Boolean): Pair<JsonObject, List<JsonObject>> {
        val events = mutableListOf<JsonObject>()
        val ui = mutableListOf<JsonObject>()
        s.custom.events.forEachIndexed { index, g ->
            val isDeviceChallenge = g.challenge?.isDeviceEvent == true
            if (!isDeviceChallenge && !s.isListed("custom:${g.id}")) return@forEachIndexed
            val times = g.times.sortedBy { it.totalMinutes }
            val absolute = g.type == CustomType.ABSOLUTE
            val id = g.id.ifBlank { "custom_%03d".format(events.size + 1) }
            ui += buildJsonObject {
                put("id", id)
                put("type", if (absolute) "absolute" else "recurring")
                if (absolute) put("date", iso(g.date ?: today)) else put("date", JsonNull)
                g.challenge?.let { c ->
                    put("challengeId", c.challengeId)
                    put("challengeRole", c.role?.let(::JsonPrimitive) ?: JsonNull)
                    put("challengeStatus", c.status?.let(::JsonPrimitive) ?: JsonNull)
                    put("startDate", c.startDate?.let { JsonPrimitive(iso(it)) } ?: JsonNull)
                    put("endDate", c.endDate?.let { JsonPrimitive(iso(it)) } ?: JsonNull)
                }
            }
            val expired = g.challenge != null && isDeviceChallenge && g.challenge.isExpired
            if (expired && !includeUiMeta) return@forEachIndexed
            val win = when {
                g.challenge != null && isDeviceChallenge && g.challenge.startDate != null && g.challenge.endDate != null ->
                    DateWindow(g.challenge.startDate, g.challenge.endDate)
                absolute -> (g.date ?: today).let { DateWindow(it, it) }
                else -> windowOr(g.window, g.days, today)
            }
            events += buildJsonObject {
                put("id", id)
                put("label", g.label.ifBlank { "Custom" })
                put("enabled", g.enabled)
                putWindow(win)
                put("display_ms", g.displayMs)
                put("days", daysOrAll(g.days))
                put("times", JsonArray(times.map(::timeObj)))
                putStyle(g.style)
                if (includeUiMeta && g.modePairId != null) put("mode_pair_id", g.modePairId)
            }
        }
        val node = buildJsonObject {
            put("enabled", s.custom.enabled)
            put("require_ack", true)
            put("display_ms", 60_000)
            put("events", JsonArray(events))
        }
        return node to ui
    }

    private fun bottleClean(s: DeviceSchedule, today: LocalDate): JsonObject {
        val b = s.bottleClean
        val w = windowOr(b.window, Weekday.ALL, today)
        return buildJsonObject {
            put("enabled", s.isListed("clean") && b.enabled)
            putWindow(w)
            put("interval_days", maxOf(1, b.intervalDays))
            put("time", timeObj(b.time))
            put("display_ms", b.displayMs)
            put("require_ack", true)
        }
    }

    private fun audio(s: DeviceSchedule): JsonObject {
        val h = s.healing
        val listed = s.isListed("healing")
        val sessions = if (listed && h.starts.isNotEmpty()) h.starts.map { st ->
            val end = st.totalMinutes + h.durationMin
            buildJsonObject {
                put("enabled", h.enabled)
                put("start_time", st.format())
                put("end_time", "%02d:%02d".format(end / 60, end % 60))
                put("days", daysOrAll(h.days))
            }
        } else emptyList()
        fun tracks(list: List<Int>) = JsonArray((list.ifEmpty { listOf(DeviceJsonBuilder.DEFAULT_MUSIC_TRACK) }).map { JsonPrimitive(it) })
        return buildJsonObject {
            put("volume", s.audio.volume)
            put("pomodoro", buildJsonObject { put("enabled", s.audio.pomodoroEnabled); put("tracks", tracks(s.pomodoro.tracks)) })
            put("meditation", buildJsonObject { put("enabled", s.audio.meditationEnabled); put("tracks", tracks(s.audio.meditationTracks)) })
            put("healing", buildJsonObject {
                put("enabled", listed && h.enabled)
                put("require_dock", h.requireDock)
                put("tracks", tracks(h.tracks))
            })
            put("healing_schedules", JsonArray(sessions))
        }
    }

    private fun pomodoro(s: DeviceSchedule, today: LocalDate): JsonObject {
        val p = s.pomodoro
        val w = windowOr(p.window, p.days, today)
        fun counter(c: CounterStyle) = buildJsonObject {
            put("x", c.x); put("y", c.y); put("text_size", c.textSize); put("text_color", c.textColor); put("text_align", c.textAlign)
        }
        return buildJsonObject {
            put("enabled", s.isListed("pomodoro") && p.enabled)
            putWindow(w)
            put("days", daysOrAll(p.days))
            put("focus_min", p.focusMin)
            put("break_min", p.breakMin)
            put("laps", JsonArray(p.starts.map { st ->
                buildJsonObject { put("start", timeObj(st)); put("cycles", POMODORO_LAP_CYCLES_ON_WIRE) }
            }))
            put("focus_counter", counter(p.focusCounter))
            put("break_counter", counter(p.breakCounter))
        }
    }

    private fun uiMeta(s: DeviceSchedule, today: LocalDate): JsonObject = buildJsonObject {
        put("v", 1)
        put("habits", JsonArray(s.habitIds.toList().map(::JsonPrimitive)))
        put("goal_ml", s.goalMl)
        put("pomodoro", buildJsonObject { put("cycles", s.pomodoro.cycles) })
        put("music_tracks", buildJsonObject {
            put("pomodoro", JsonArray(s.pomodoro.tracks.map(::JsonPrimitive)))
            put("meditation", JsonArray(s.audio.meditationTracks.map(::JsonPrimitive)))
            put("healing", JsonArray(s.healing.tracks.map(::JsonPrimitive)))
        })
        put("custom", JsonArray(custom(s, today, true).second))
    }

    /** JavaScript `Math.round` (rounds .5 up). */
    private fun jsRound(v: Double): Int = floor(v + 0.5).toInt()
}

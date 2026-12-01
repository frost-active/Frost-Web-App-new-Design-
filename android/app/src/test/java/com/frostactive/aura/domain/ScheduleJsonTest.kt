package com.frostactive.aura.domain

import com.frostactive.aura.domain.model.DateWindow
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.model.Weekday
import com.frostactive.aura.domain.schedule.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ScheduleJsonTest {
    private val today = LocalDate.of(2026, 7, 20) // a Monday

    private fun listedDefault(): DeviceSchedule {
        val d = DeviceSchedule.factoryDefault()
        return d.copy(habitIds = linkedSetOf("water", "stretch", "eye", "walk", "meditation", "clean", "healing", "pomodoro"))
    }

    @Test fun `schema header and top level key order match the web exporter`() {
        val json = DeviceJsonBuilder.build(listedDefault(), today)
        assertEquals(listOf("_meta", "reminders", "audio", "pomodoro"), json.keys.toList())
        assertEquals(6, json["_meta"]!!.jsonObject["schema_ver"]!!.jsonPrimitive.int)
        assertEquals("FROST", json["_meta"]!!.jsonObject["device"]!!.jsonPrimitive.content)
        assertEquals(
            listOf("hydration", "stretch", "eye", "walk", "bottle_clean", "meditation", "medication", "custom"),
            json["reminders"]!!.jsonObject.keys.toList(),
        )
    }

    @Test fun `window reminders emit absolute times sorted and deduplicated with every-day as empty list`() {
        val s = listedDefault().let {
            it.copy(stretch = it.stretch.copy(times = listOf(TimeOfDay(15, 0), TimeOfDay(9, 30), TimeOfDay(15, 0))))
        }
        val node = DeviceJsonBuilder.build(s, today)["reminders"]!!.jsonObject["stretch"]!!.jsonObject
        assertEquals(listOf("enabled", "start_date", "end_date", "days", "abs", "display_ms", "require_ack"), node.keys.toList())
        val times = node["abs"]!!.jsonObject["times"]!!.jsonArray.map { it.jsonObject["h"]!!.jsonPrimitive.int * 60 + it.jsonObject["m"]!!.jsonPrimitive.int }
        assertEquals(listOf(570, 900), times)
        assertTrue(node["days"]!!.jsonArray.isEmpty())
        assertEquals(60000, node["display_ms"]!!.jsonPrimitive.int)
        assertEquals("2026-07-20", node["start_date"]!!.jsonPrimitive.content)
        // 21 active days from Mon 20 Jul → Sun 9 Aug
        assertEquals("2026-08-09", node["end_date"]!!.jsonPrimitive.content)
    }

    @Test fun `specific weekdays are listed Monday first`() {
        val s = listedDefault().let { it.copy(walk = it.walk.copy(days = setOf(Weekday.SUN, Weekday.WED, Weekday.MON))) }
        val days = DeviceJsonBuilder.build(s, today)["reminders"]!!.jsonObject["walk"]!!.jsonObject["days"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("mon", "wed", "sun"), days)
    }

    @Test fun `habits not on the list are emitted disabled (parked)`() {
        val s = listedDefault().copy(habitIds = linkedSetOf("water"))
        val r = DeviceJsonBuilder.build(s, today)["reminders"]!!.jsonObject
        assertTrue(r["hydration"]!!.jsonObject["enabled"]!!.jsonPrimitive.boolean)
        assertFalse(r["stretch"]!!.jsonObject["enabled"]!!.jsonPrimitive.boolean)
        assertFalse(r["meditation"]!!.jsonObject["enabled"]!!.jsonPrimitive.boolean)
    }

    @Test fun `meditation end is start plus duration`() {
        val s = listedDefault().copy(meditation = MeditationHabit(start = TimeOfDay(23, 45), durationSec = 1800))
        val t = DeviceJsonBuilder.build(s, today)["reminders"]!!.jsonObject["meditation"]!!.jsonObject["times"]!!.jsonArray[0].jsonObject
        assertEquals(23, t["start"]!!.jsonObject["h"]!!.jsonPrimitive.int)
        assertEquals(45, t["start"]!!.jsonObject["m"]!!.jsonPrimitive.int)
        assertEquals(0, t["end"]!!.jsonObject["h"]!!.jsonPrimitive.int)
        assertEquals(15, t["end"]!!.jsonObject["m"]!!.jsonPrimitive.int)
    }

    @Test fun `pomodoro laps carry web parity cycles and audio falls back to track 46`() {
        val json = DeviceJsonBuilder.build(listedDefault(), today)
        val laps = json["pomodoro"]!!.jsonObject["laps"]!!.jsonArray
        assertEquals(2, laps.size)
        assertEquals(DeviceJsonBuilder.POMODORO_LAP_CYCLES_ON_WIRE, laps[0].jsonObject["cycles"]!!.jsonPrimitive.int)
        val tracks = json["audio"]!!.jsonObject["healing"]!!.jsonObject["tracks"]!!.jsonArray.map { it.jsonPrimitive.int }
        assertEquals(listOf(46), tracks)
        val sessions = json["audio"]!!.jsonObject["healing_schedules"]!!.jsonArray
        assertEquals("11:00", sessions[0].jsonObject["start_time"]!!.jsonPrimitive.content)
        assertEquals("12:00", sessions[0].jsonObject["end_time"]!!.jsonPrimitive.content)
    }

    @Test fun `custom one-off habit uses a single-day window and recurring uses its streak window`() {
        val once = CustomHabit("custom_001", "Birthday", times = listOf(TimeOfDay(17, 10)), type = CustomType.ABSOLUTE, date = LocalDate.of(2026, 8, 1), days = emptySet())
        val rec = CustomHabit("custom_002", "Journal", times = listOf(TimeOfDay(21, 0)), window = DateWindow(today, LocalDate.of(2026, 7, 31)))
        val s = listedDefault().copy(
            custom = CustomSettings(true, listOf(once, rec)),
            habitIds = linkedSetOf("custom:custom_001", "custom:custom_002"),
        )
        val ev = DeviceJsonBuilder.build(s, today)["reminders"]!!.jsonObject["custom"]!!.jsonObject["events"]!!.jsonArray
        assertEquals("2026-08-01", ev[0].jsonObject["start_date"]!!.jsonPrimitive.content)
        assertEquals("2026-08-01", ev[0].jsonObject["end_date"]!!.jsonPrimitive.content)
        assertEquals("2026-07-31", ev[1].jsonObject["end_date"]!!.jsonPrimitive.content)
    }

    @Test fun `expired challenge device events are dropped from the device copy but kept in ui_meta`() {
        val link = ChallengeLink("c1", "device", "completed", LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 7))
        val ev = CustomHabit("evt_1", "Walk club", times = listOf(TimeOfDay(7, 0)), challenge = link)
        val s = listedDefault().copy(custom = CustomSettings(true, listOf(ev)))
        val device = DeviceJsonBuilder.build(s, today)["reminders"]!!.jsonObject["custom"]!!.jsonObject["events"]!!.jsonArray
        assertEquals(0, device.size)
        val cloud = DeviceJsonBuilder.build(s, today, includeUiMeta = true)
        assertEquals(1, cloud["reminders"]!!.jsonObject["custom"]!!.jsonObject["events"]!!.jsonArray.size)
        assertEquals("c1", cloud["ui_meta"]!!.jsonObject["custom"]!!.jsonArray[0].jsonObject["challengeId"]!!.jsonPrimitive.content)
    }

    @Test fun `cloud copy round-trips through the parser to an identical document`() {
        val med = Medicine("med_001", "Vitamin D", start = today, doses = listOf(TimeOfDay(8, 0), TimeOfDay(20, 0)), days = setOf(Weekday.MON, Weekday.FRI))
        val cus = CustomHabit("custom_001", "Stretch break", times = listOf(TimeOfDay(11, 15)), days = setOf(Weekday.TUE, Weekday.THU))
        val s = listedDefault().copy(
            medication = MedicationSettings(true, 10, 60000, listOf(med)),
            custom = CustomSettings(true, listOf(cus)),
            goalMl = 2500,
            pomodoro = Pomodoro(cycles = 3, tracks = listOf(7, 9)),
            habitIds = linkedSetOf("water", "stretch", "eye", "walk", "meditation", "clean", "healing", "pomodoro", "meds:med_001", "custom:custom_001"),
        )
        val first = DeviceJsonBuilder.build(s, today, includeUiMeta = true)
        val parsed = SyncedConfigParser.parse(first)
        assertEquals(2500, parsed.schedule.goalMl)
        assertEquals(3, parsed.schedule.pomodoro.cycles)
        assertEquals(listOf(7, 9), parsed.schedule.pomodoro.tracks)
        assertEquals(s.habitIds.toList(), parsed.habitIds)
        val second = DeviceJsonBuilder.build(parsed.schedule, today, includeUiMeta = true)
        assertEquals(stableStringify(first), stableStringify(second))
        assertEquals(21, parsed.streakDays["water"])
    }

    @Test fun `parser rejects a document without reminders`() {
        assertThrows(UnsupportedConfigException::class.java) { SyncedConfigParser.parse(buildJsonObject { put("x", 1) }) }
    }

    @Test fun `parser reads the older flat shape and infers the habit list`() {
        val legacy = Json.parseToJsonElement(
            """{"reminders":{"hydration":{"enabled":true,"mode":"interval","interval_ms":7200000,"start_hour":8,"start_min":0,"end_hour":12,"end_min":0,"display_ms":60000,"days":[]},
               "meditation":{"enabled":true,"sh":6,"sm":30,"display_sec":900,"days":["mon"]}},
               "bottle_clean":{"enabled":true,"interval_days":2,"hour":19,"minute":5,"display_ms":60000},
               "audio":{"volume":12,"healing":{"enabled":false}},"pomodoro":{"enabled":false,"focus_min":30,"break_min":10,"laps":[{"sh":9,"sm":0}]}}""",
        )
        val m = SyncedConfigParser.parse(legacy)
        assertEquals(listOf(8, 10, 12), m.schedule.hydration.times.map { it.hour })
        assertEquals(TimeOfDay(6, 30), m.schedule.meditation.start)
        assertEquals(900, m.schedule.meditation.durationSec)
        assertEquals(setOf(Weekday.MON), m.schedule.meditation.days)
        assertEquals(TimeOfDay(19, 5), m.schedule.bottleClean.time)
        assertEquals(2, m.schedule.bottleClean.intervalDays)
        assertEquals(12, m.schedule.audio.volume)
        assertEquals(listOf(TimeOfDay(9, 0)), m.schedule.pomodoro.starts)
        assertTrue("water" in m.habitIds && "meditation" in m.habitIds && "clean" in m.habitIds)
        assertFalse("pomodoro" in m.habitIds)
    }

    @Test fun `sync dates move start forward only and validate end`() {
        val cfg = buildJsonObject {
            put("reminders", buildJsonObject {
                put("hydration", buildJsonObject { put("enabled", true); put("start_date", "2026-07-01"); put("end_date", "2026-07-30") })
                put("walk", buildJsonObject { put("enabled", true); put("start_date", "2026-08-05"); put("end_date", "2026-08-30") })
                put("eye", buildJsonObject { put("enabled", false); put("start_date", "2026-01-01"); put("end_date", "bad") })
            })
        }
        val out = SyncDates.withCurrentSyncStartDates(cfg, today)["reminders"]!!.jsonObject
        assertEquals("2026-07-20", out["hydration"]!!.jsonObject["start_date"]!!.jsonPrimitive.content)
        assertEquals("2026-08-05", out["walk"]!!.jsonObject["start_date"]!!.jsonPrimitive.content)
        assertEquals("2026-01-01", out["eye"]!!.jsonObject["start_date"]!!.jsonPrimitive.content) // disabled → untouched
    }

    @Test fun `sync dates reject an end date before the start`() {
        val cfg = buildJsonObject {
            put("reminders", buildJsonObject {
                put("hydration", buildJsonObject { put("enabled", true); put("label", "Water"); put("start_date", "2026-07-01"); put("end_date", "2026-07-10") })
            })
        }
        val e = assertThrows(SyncValidationException::class.java) { SyncDates.withCurrentSyncStartDates(cfg, today) }
        assertTrue(e.message!!.contains("end date (2026-07-10) is before the start date (2026-07-20)"))
    }

    @Test fun `challenge managed events are exempt from start date rewriting`() {
        val cfg = buildJsonObject {
            put("reminders", buildJsonObject {
                put("custom", buildJsonObject { put("events", buildJsonArray {
                    add(buildJsonObject { put("id", "evt"); put("enabled", true); put("start_date", "2026-09-01"); put("end_date", "2026-09-10") })
                }) })
            })
            put("ui_meta", buildJsonObject { put("custom", buildJsonArray { add(buildJsonObject { put("id", "evt"); put("challengeRole", "device") }) }) })
        }
        val ev = SyncDates.withCurrentSyncStartDates(cfg, LocalDate.of(2026, 9, 5))["reminders"]!!.jsonObject["custom"]!!.jsonObject["events"]!!.jsonArray[0].jsonObject
        assertEquals("2026-09-01", ev["start_date"]!!.jsonPrimitive.content)
    }
}

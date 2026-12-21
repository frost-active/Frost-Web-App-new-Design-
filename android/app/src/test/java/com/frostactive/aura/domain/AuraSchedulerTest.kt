package com.frostactive.aura.domain

import com.frostactive.aura.domain.assistant.*
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.model.Weekday
import com.frostactive.aura.domain.schedule.DeviceJsonBuilder
import com.frostactive.aura.domain.schedule.DeviceSchedule
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime

/** Ports of tests/aiHabitConfig.test.mjs, plus the Android apply-to-draft step. */
class AuraSchedulerTest {
    private val today = LocalDate.of(2026, 10, 29)
    private val url = "https://scheduler.test/parse"
    private val baseSchedule = DeviceSchedule.factoryDefault().copy(habitIds = setOf("water", "eye", "stretch", "walk", "meditation", "clean", "healing", "pomodoro"))
    private val base: JsonObject = DeviceJsonBuilder.build(baseSchedule, today)

    // ---- helpers ------------------------------------------------------------------------------------

    private fun j(s: String): JsonElement = Json.parseToJsonElement(s)

    /** Returns [obj] with the value at the dotted [path] replaced. */
    private fun set(obj: JsonObject, path: String, value: JsonElement): JsonObject {
        val keys = path.split('.')
        fun go(o: JsonObject, i: Int): JsonObject {
            val k = keys[i]
            return if (i == keys.lastIndex) JsonObject(o + (k to value))
            else JsonObject(o + (k to go(o[k] as? JsonObject ?: JsonObject(emptyMap()), i + 1)))
        }
        return go(obj, 0)
    }

    private fun get(obj: JsonElement, path: String): JsonElement? =
        path.split('.').fold<String, JsonElement?>(obj) { acc, k -> (acc as? JsonArray)?.getOrNull(k.toIntOrNull() ?: -1) ?: (acc as? JsonObject)?.get(k) }

    private fun days(vararg d: String) = JsonArray(d.map { JsonPrimitive(it) })

    private class FakeTransport(vararg responses: AuraHttpResponse) : AuraTransport {
        val queue = ArrayDeque(responses.toList())
        val requests = mutableListOf<Pair<String, JsonObject>>()
        var fail: Exception? = null
        override suspend fun post(url: String, jsonBody: String): AuraHttpResponse {
            fail?.let { throw it }
            requests += url to Json.parseToJsonElement(jsonBody).jsonObject
            return queue.removeFirst()
        }
    }

    private fun ok(body: JsonElement) = AuraHttpResponse(200, body.toString())
    private fun okData(data: JsonObject, extra: Map<String, JsonElement> = emptyMap()) = ok(JsonObject(mapOf("data" to data) + extra))

    private fun scheduler(t: FakeTransport) = AuraScheduler(url, t, initialConfiguration = base)

    // ---- category selection ------------------------------------------------------------------------

    @Test fun `detects changed predefined reminder categories`() {
        var updated = set(base, "reminders.hydration.abs.times", j("""[{"h":8,"m":0}]"""))
        updated = set(updated, "reminders.eye.enabled", JsonPrimitive(false))
        updated = set(updated, "reminders.medication.enabled", JsonPrimitive(true))
        updated = set(updated, "reminders.bottle_clean.time", j("""{"h":19,"m":0}"""))
        updated = set(updated, "pomodoro.enabled", JsonPrimitive(false))
        assertEquals(listOf("water", "meds", "eye", "clean", "pomodoro"), AuraText.changedCategories(base, updated))
        // 8 and 8.0 are the same number
        assertEquals(emptyList<String>(), AuraText.changedCategories(set(base, "reminders.walk.display_ms", JsonPrimitive(60000.0)), base))
    }

    @Test fun `filters unrelated scheduler defaults out of the requested preset change`() = runTest {
        var updated = set(base, "reminders.hydration.abs.times", j("""[{"h":8,"m":0},{"h":10,"m":0}]"""))
        updated = set(updated, "reminders.hydration.days", days("mon", "tue", "wed", "thu", "fri"))
        updated = set(updated, "reminders.medication.enabled", JsonPrimitive(true))
        updated = set(updated, "reminders.bottle_clean.end_date", JsonPrimitive("2026-11-05"))
        val r = scheduler(FakeTransport(okData(updated))).send("Change hydration to every 2 hours") as AuraResult.Scheduled
        assertFalse(r.partial)
        assertEquals(listOf("water"), r.changedCategories)
    }

    @Test fun `applies only the first requested preset and reads the streak length`() = runTest {
        var updated = set(base, "reminders.medication.enabled", JsonPrimitive(true))
        updated = set(updated, "reminders.medication.medicines", j("""[{"id":"med_001","name":"Vitamin","doses":[{"h":8,"m":0}]}]"""))
        updated = set(updated, "reminders.hydration.abs.times", j("""[{"h":8,"m":0}]"""))
        val r = scheduler(FakeTransport(okData(updated))).send("Schedule medication at 8am with water and a 14-day streak") as AuraResult.Scheduled
        assertEquals(listOf("meds"), r.changedCategories)
        assertEquals(14, r.requestedStreakDays)
    }

    @Test fun `keeps an unknown named habit custom with its exact streak`() = runTest {
        var updated = set(base, "reminders.custom.enabled", JsonPrimitive(true))
        updated = set(updated, "reminders.custom.events", j("""[{"label":"Reading","times":[{"h":21,"m":0}],"days":[],"start_date":"2026-10-29","end_date":"2026-11-18","enabled":true}]"""))
        updated = set(updated, "reminders.medication.enabled", JsonPrimitive(true))
        val r = scheduler(FakeTransport(okData(updated))).send("Add a Reading habit at 9pm with streak is 12 days") as AuraResult.Scheduled
        assertEquals(listOf("custom"), r.changedCategories)
        assertEquals(12, r.requestedStreakDays)
        assertEquals(12, r.changes.added.single().streakDays)
    }

    @Test fun `preserves the intended habit and streak across a follow-up question`() = runTest {
        var updated = set(base, "reminders.hydration.days", days("mon", "tue", "wed", "thu", "fri"))
        updated = set(updated, "reminders.medication.enabled", JsonPrimitive(true))
        val t = FakeTransport(
            ok(j("""{"reply":"Which days should I use?","needs_input":true,"pending":{"kind":"days"}}""")),
            okData(updated, mapOf("summary" to j("""["Hydration scheduled on weekdays."]"""))),
        )
        val s = scheduler(t)
        assertTrue(s.send("Set hydration on a 2-hour interval") is AuraResult.Question)
        val r = s.send("Weekdays, with a streak of 14 days") as AuraResult.Scheduled
        assertEquals(listOf("water"), r.changedCategories)
        assertEquals(14, r.requestedStreakDays)
        assertEquals(j("""{"kind":"days"}"""), t.requests[1].second["pending"])
    }

    @Test fun `applies requested weekdays to the returned preset`() = runTest {
        val updated = set(base, "reminders.walk.end_date", JsonPrimitive("2027-10-29"))
        val r = scheduler(FakeTransport(okData(updated))).send("Set Walk active days Monday to Friday and streak days to 14") as AuraResult.Scheduled
        assertEquals(listOf("walk"), r.changedCategories)
        assertEquals(listOf("mon", "tue", "wed", "thu", "fri"), r.requestedActiveDays)
        assertEquals(days("mon", "tue", "wed", "thu", "fri"), get(r.configuration, "reminders.walk.days"))
        assertEquals(14, r.requestedStreakDays)
    }

    // ---- medication ----------------------------------------------------------------------------------

    private fun withMeds(meds: String) = set(set(base, "reminders.medication.enabled", JsonPrimitive(true)), "reminders.medication.medicines", j(meds))

    @Test fun `keeps medication days aligned with the summary for the named medicine`() = runTest {
        val updated = withMeds("""[{"id":"med_001","label":"Vitamin B","days":["mon","sun"],"doses":[{"h":18,"m":0}]},{"id":"med_002","label":"Vitamin C","days":["tue"],"doses":[{"h":9,"m":0}]}]""")
        val reply = "Medication 'Vitamin B': 6:00 PM · Mon, Wed, Sun · 31 Oct 2026 → 20 Dec 2026"
        val r = scheduler(FakeTransport(okData(updated, mapOf("reply" to JsonPrimitive(reply))))).send("Update medication Vitamin B") as AuraResult.Scheduled
        assertEquals(days("mon", "wed", "sun"), get(r.configuration, "reminders.medication.medicines.0.days"))
        assertEquals(days("tue"), get(r.configuration, "reminders.medication.medicines.1.days"))
        assertEquals(listOf("meds"), r.changedCategories)
    }

    @Test fun `drops the Take Pill template unless the user asked for it`() = runTest {
        val meds = """[{"id":"med_001","label":"Take Pill","days":["mon"],"doses":[{"h":10,"m":0}]},{"id":"med_002","label":"Vitamin B","days":["mon","wed","sun"],"doses":[{"h":20,"m":0}]}]"""
        val t = FakeTransport(okData(withMeds(meds)))
        val r = scheduler(t).send("Add medication named Vitamin B on Monday, Wednesday and Sunday") as AuraResult.Scheduled
        assertEquals(JsonArray(emptyList()), get(t.requests[0].second, "current_config.reminders.medication.medicines"))
        assertEquals(listOf("Vitamin B"), (get(r.configuration, "reminders.medication.medicines") as JsonArray).map { it.jsonObject["label"]!!.jsonPrimitive.content })

        val kept = scheduler(FakeTransport(okData(withMeds(meds)))).send("Add Take Pill and Vitamin B") as AuraResult.Scheduled
        assertEquals(2, (get(kept.configuration, "reminders.medication.medicines") as JsonArray).size)
    }

    @Test fun `tolerates a one-letter weekday typo`() = runTest {
        val updated = withMeds("""[{"id":"med_001","label":"Vitamin B","days":["mon","sun"],"doses":[{"h":20,"m":0}]}]""")
        val r = scheduler(FakeTransport(okData(updated))).send("Add medication named Vitamin B only on Monday, wednesdat and Sunday till 20 dec 2026") as AuraResult.Scheduled
        assertEquals(listOf("mon", "wed", "sun"), r.requestedActiveDays)
        assertEquals(days("mon", "wed", "sun"), get(r.configuration, "reminders.medication.medicines.0.days"))
    }

    @Test fun `explicit medication weekdays override the summary for the named medicine only`() = runTest {
        val updated = withMeds("""[{"id":"med_001","label":"Vitamin B","days":["mon","sun"],"doses":[{"h":18,"m":0}]},{"id":"med_002","label":"Vitamin C","days":["tue"],"doses":[{"h":9,"m":0}]}]""")
        val summary = j("""["Medication 'Vitamin B': 6:00 PM · Mon, Wed, Sun · 31 Oct 2026 → 20 Dec 2026"]""")
        val r = scheduler(FakeTransport(okData(updated, mapOf("summary" to summary)))).send("Set medication Vitamin B active days Monday and Friday") as AuraResult.Scheduled
        assertEquals(days("mon", "fri"), get(r.configuration, "reminders.medication.medicines.0.days"))
        assertEquals(days("tue"), get(r.configuration, "reminders.medication.medicines.1.days"))
    }

    // ---- custom habits --------------------------------------------------------------------------------

    @Test fun `applies selected active days to only the new custom habit`() = runTest {
        val all = """["mon","tue","wed","thu","fri","sat","sun"]"""
        val existing = set(set(base, "reminders.custom.enabled", JsonPrimitive(true)), "reminders.custom.events",
            j("""[{"id":"custom_001","label":"Existing","enabled":true,"h":8,"m":0,"days":$all}]"""))
        val updated = set(existing, "reminders.custom.events", j("""[
            {"id":"custom_001","label":"Existing","enabled":true,"h":8,"m":0,"days":$all},
            {"id":"custom_002","label":"Reading","enabled":true,"h":21,"m":0,"days":$all},
            {"id":"custom_003","label":"Other","enabled":true,"h":9,"m":0,"days":$all}]"""))
        val s = scheduler(FakeTransport(okData(existing), okData(updated)))
        s.send("Add an Existing habit at 8am")
        val r = s.send("Add a Reading habit on Mondays and Thursdays with a 10-day streak") as AuraResult.Scheduled
        assertEquals(listOf("custom"), r.changedCategories)
        assertEquals(j(all), get(r.configuration, "reminders.custom.events.0.days"))
        assertEquals(days("mon", "thu"), get(r.configuration, "reminders.custom.events.1.days"))
        assertEquals(j(all), get(r.configuration, "reminders.custom.events.2.days"))
        val added = r.changes.added.single()
        assertEquals("Reading", added.label)
        assertEquals(listOf("mon", "thu"), added.days)
        assertEquals(10, added.streakDays)
    }

    @Test fun `carries pending questions and reports the new custom habit`() = runTest {
        var updated = set(base, "reminders.custom.enabled", JsonPrimitive(true))
        updated = set(updated, "reminders.custom.events", j("""[{"label":"Empty template","times":[],"days":[],"enabled":true},
            {"label":"Read","times":[{"h":21,"m":0}],"days":["mon","wed"],"start_date":"2026-10-26","end_date":"2026-11-25","enabled":true}]"""))
        val t = FakeTransport(ok(j("""{"reply":"Which days?","needs_input":true,"pending":{"kind":"days"}}""")), okData(updated))
        val s = scheduler(t)
        assertEquals(AuraResult.Question("Which days?"), s.send("Add a reading habit"))
        val r = s.send("Monday and Wednesday with a 30-day streak") as AuraResult.Scheduled
        assertEquals(url, t.requests[0].first)
        assertNull(t.requests[0].second["pending"])
        assertEquals(j("""{"kind":"days"}"""), t.requests[1].second["pending"])
        assertEquals("Read", r.changes.added.single().label)
        assertEquals(30, r.changes.added.single().streakDays)
        assertEquals(listOf("mon", "wed"), s.habits[0].days)
        assertEquals(listOf("custom"), r.changedCategories)
    }

    @Test fun `normalizes times and treats all seven weekdays as every day`() {
        val h = AuraText.normalizeHabit(j("""{"label":" Read ","times":[{"h":20,"m":0},"07:30"],"days":["MON","tue","wed","thu","fri","sat","sun"]}"""))
        assertEquals("Read", h.label)
        assertEquals(listOf(AuraTime(7, 30), AuraTime(20, 0)), h.times)
        assertEquals(emptyList<String>(), h.days)
        assertEquals(21, h.streakDays)
        assertEquals(listOf(AuraTime(16, 30)), AuraText.normalizeHabit(j("""{"label":"Walk","h":16,"m":30}""")).times)
        assertEquals(21, AuraText.normalizeHabit(j("""{"label":"x","h":1,"start_date":"2026-13-40","end_date":"2026-11-01"}""")).streakDays)
    }

    // ---- replies and errors ---------------------------------------------------------------------------

    @Test fun `returns backend replies with the scheduled configuration`() = runTest {
        val body = j("""{"reply":"Pomodoro is configured for 4 cycles.","summary":["Pomodoro: 9:00 AM · 4 cycles"],"notes":["Kept focus."],"invalid":[{"reason":"One time was outside the window."}]}""").jsonObject
        val updated = set(base, "pomodoro.cycles", JsonPrimitive(4))
        val r = scheduler(FakeTransport(ok(JsonObject(body + ("data" to updated))))).send("Pomodoro for 4 cycles") as AuraResult.Scheduled
        assertEquals("Pomodoro is configured for 4 cycles.", r.reply)
        assertEquals(listOf("Pomodoro: 9:00 AM · 4 cycles"), r.summary)
        assertEquals(listOf("Kept focus."), r.notes)
        assertEquals(listOf("One time was outside the window."), r.invalid)
    }

    @Test fun `network failure is reported as an error`() = runTest {
        val t = FakeTransport().apply { fail = IOException("offline") }
        val r = scheduler(t).send("Add reading at 9pm") as AuraResult.Error
        assertEquals("network", r.kind)
        assertTrue(r.message.contains("scheduler.test"))
    }

    @Test fun `malformed and failed responses are errors`() = runTest {
        assertEquals("parse", (scheduler(FakeTransport(AuraHttpResponse(200, "null"))).send("Add a habit") as AuraResult.Error).kind)
        val e = scheduler(FakeTransport(AuraHttpResponse(400, """{"error":"Bad request","message":"Please provide a valid start time."}"""))).send("Add a habit") as AuraResult.Error
        assertEquals("backend", e.kind)
        assertTrue(e.message.contains("HTTP 400")); assertTrue(e.message.contains("Bad request")); assertTrue(e.message.contains("valid start time"))
        val plain = scheduler(FakeTransport(AuraHttpResponse(400, "The scheduler could not find the required 'start' field."))).send("x") as AuraResult.Error
        assertTrue(plain.message.contains("HTTP 400") && plain.message.contains("required 'start' field"))
        val noErrorField = scheduler(FakeTransport(AuraHttpResponse(400, """{"message":"The Pomodoro start time is missing."}"""))).send("x") as AuraResult.Error
        assertTrue(noErrorField.message.contains("start time is missing"))
        assertEquals(AuraResult.Question("Your schedule is ready."), scheduler(FakeTransport(AuraHttpResponse(200, "Your schedule is ready."))).send("What is in my schedule?"))
        assertEquals(AuraResult.Empty, scheduler(FakeTransport()).send("   "))
    }

    @Test fun `text heuristics`() {
        assertEquals(listOf("sat", "sun"), AuraText.requestedActiveDays("Set Meditation on weekends"))
        assertEquals(listOf("mon", "tue", "wed", "thu"), AuraText.requestedActiveDays("weekdays except friday"))
        assertNull(AuraText.requestedActiveDays("add a walk at 4pm"))
        assertEquals(8, AuraText.requestedStreakDays("30 minutes, streak length 8"))
        assertEquals(90, AuraText.requestedStreakDays("a 120-day streak"))
        assertEquals(setOf("walk"), AuraText.mentionedCategories("Add walk at 4pm", base))
        assertEquals(setOf("custom"), AuraText.mentionedCategories("new habit named Walk the dog", base))
    }

    // ---- landing the answer in the draft -------------------------------------------------------------

    @Test fun `applying a preset answer replaces only that habit and lists it`() = runTest {
        var updated = set(base, "reminders.walk.abs.times", j("""[{"h":16,"m":0}]"""))
        updated = set(updated, "reminders.eye.enabled", JsonPrimitive(false))   // unrelated noise
        val r = scheduler(FakeTransport(okData(updated))).send("Add walk at 4pm with a 10 day streak") as AuraResult.Scheduled
        val draft = baseSchedule.copy(habitIds = setOf("water", "eye"))
        val out = AuraApply.apply(draft, r, today, LocalTime.NOON)!!
        assertEquals(listOf("walk"), out.habitIds)
        assertEquals(listOf(TimeOfDay(16, 0)), out.schedule.walk.times)
        assertTrue("walk" in out.schedule.habitIds)
        assertTrue(out.schedule.eye.enabled)
        assertEquals(10, out.schedule.walk.window!!.activeDays(out.schedule.walk.days))
    }

    @Test fun `applying a custom answer creates the habit once and updates it by label`() = runTest {
        var updated = set(base, "reminders.custom.enabled", JsonPrimitive(true))
        updated = set(updated, "reminders.custom.events", j("""[{"label":"Reading","times":[{"h":21,"m":0}],"days":["mon","thu"],"enabled":true}]"""))
        val r = scheduler(FakeTransport(okData(updated))).send("Add a Reading habit at 9pm with a 12-day streak") as AuraResult.Scheduled
        val first = AuraApply.apply(baseSchedule, r, today, LocalTime.NOON)!!
        val ev = first.schedule.custom.events.single()
        assertEquals("Reading", ev.label)
        assertEquals(listOf(TimeOfDay(21, 0)), ev.times)
        assertEquals(setOf(Weekday.MON, Weekday.THU), ev.days)
        assertEquals(12, ev.window!!.activeDays(ev.days))
        assertTrue("custom:${ev.id}" in first.schedule.habitIds)
        assertTrue(first.schedule.custom.enabled)

        val again = AuraApply.apply(first.schedule, r, today, LocalTime.NOON)!!
        assertEquals(1, again.schedule.custom.events.size)
    }

    @Test fun `nothing to apply returns null`() {
        val r = AuraResult.Scheduled(false, null, base, emptyList(), AiHabitChanges(emptyList(), emptyList(), emptyList()), emptyList(), null, null, emptyList(), emptyList(), emptyList(), emptyList())
        assertNull(AuraApply.apply(baseSchedule, r, today, LocalTime.NOON))
    }
}

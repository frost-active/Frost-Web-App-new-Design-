package com.frostactive.aura.domain

import com.frostactive.aura.domain.ble.*
import com.frostactive.aura.domain.challenge.*
import com.frostactive.aura.domain.habit.*
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.schedule.*
import com.frostactive.aura.domain.stats.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class FakeLink(private val replies: ArrayDeque<String>) : FrostLink {
    val sent = mutableListOf<String>()
    override var isConnected = true
    override suspend fun send(command: String) { sent += command }
    override suspend fun readStatus(): String = replies.removeFirstOrNull() ?: error("no scripted reply")
}

class StatisticsParserTest {
    @Test fun `parses positional and named metric lines`() {
        val lines = listOf(
            "STATS_BEGIN:v1", "DAY:20260724", "HYD:1500,2000,6,2", "STR:3,1", "EYE: ack=4 miss=2", "WALK=2,0",
            "MEDIT:1,0", "MED:2,1", "MED:1,0", "CUSTOM:1,1", "STATS_END",
        )
        val d = StatisticsParser.parse(lines).single()
        assertEquals("2026-07-24", d.date)
        assertEquals(1500, d.hydMl); assertEquals(2000, d.hydGoalMl); assertEquals(6, d.hydAck); assertEquals(2, d.hydMiss)
        assertEquals(3, d.strAck); assertEquals(1, d.strMiss)
        assertEquals(4, d.eyeAck); assertEquals(2, d.eyeMiss)
        assertEquals(2, d.walkAck)
        assertEquals(3, d.medAck); assertEquals(1, d.medMiss); assertEquals(2, d.medEntries.size)
        assertEquals(1, d.custEntries.size)
    }

    @Test fun `three value hydration is ml ack miss and metrics outside a day are ignored`() {
        val d = StatisticsParser.parse(listOf("HYD:9,9,9", "DAY:2026-01-02", "HYD:800,3,1", "DAY_END", "STR:5,5")).single()
        assertEquals(800, d.hydMl); assertEquals(0, d.hydGoalMl); assertEquals(3, d.hydAck); assertEquals(0, d.strAck)
    }

    @Test fun `invalid day date drops its metrics`() {
        assertTrue(StatisticsParser.parse(listOf("DAY:garbage", "HYD:1,2,3,4")).isEmpty())
    }
}

class StatsMathTest {
    private fun day(date: String, ml: Int, ack: Int = 0, miss: Int = 0) = DayStats(date, hydMl = ml, eyeAck = ack, eyeMiss = miss)

    @Test fun `range slices the last stored records`() {
        val all = (1..40).map { day("2026-03-%02d".format(it.coerceAtMost(28)) + if (it > 28) "x" else "", it) }.filter { !it.date.endsWith("x") }
        assertEquals(1, StatsMath.recordsForRange(all, StatsRange.DAY).size)
        assertEquals(7, StatsMath.recordsForRange(all, StatsRange.WEEK).size)
        assertEquals(28, StatsMath.recordsForRange(all, StatsRange.MONTH).size)
    }

    @Test fun `hydration goal met days and trailing streak`() {
        val all = listOf(day("2026-07-20", 2100), day("2026-07-21", 900), day("2026-07-22", 2000), day("2026-07-23", 2500))
        val h = StatsMath.hydration(all, StatsRange.WEEK, 2000)
        assertEquals(3, h.goalMetDays); assertEquals(2, h.streak); assertEquals(14000, h.periodGoal); assertEquals(7500, h.total)
    }

    @Test fun `goal falls back to latest record then 2000`() {
        assertEquals(1800, StatsMath.dailyGoal(null, listOf(DayStats("2026-07-20", hydGoalMl = 1800))))
        assertEquals(2000, StatsMath.dailyGoal(0, emptyList()))
    }

    @Test fun `adherence is ack over ack plus miss`() {
        val s = StatsMath.categoryStat(listOf(day("2026-07-20", 0, 3, 1), day("2026-07-21", 0, 1, 3)), StatCategory.EYE)
        assertEquals(4, s.done); assertEquals(8, s.due); assertEquals(0.5, s.rate, 1e-9)
    }
}

class FrostSessionTest {
    @Test fun `json upload follows begin chunk end with 40 char chunks`() = runTest {
        val link = FakeLink(ArrayDeque(listOf("OK:JSON_BEGIN", "OK:JSON_APPLIED")))
        val cfg = buildJsonObject { put("a", "x".repeat(100)) }
        FrostSession(link).sendJsonConfiguration(cfg)
        val s = link.sent
        assertEquals("JSON_BEGIN", s.first()); assertEquals("JSON_END", s.last())
        val chunks = s.drop(1).dropLast(1)
        assertTrue(chunks.all { it.startsWith("JSON_CHUNK:") && it.removePrefix("JSON_CHUNK:").length <= 40 })
        assertEquals(cfg.toString(), chunks.joinToString("") { it.removePrefix("JSON_CHUNK:") })
    }

    @Test fun `json upload fails when the device does not apply it`() = runTest {
        val link = FakeLink(ArrayDeque(listOf("OK:JSON_BEGIN", "ERROR:BAD")))
        val e = runCatching { FrostSession(link).sendJsonConfiguration(buildJsonObject { put("a", 1) }) }.exceptionOrNull()
        assertTrue(e is FrostProtocolException && e.status == "ERROR:BAD" && "ERROR" !in e.message!!)
    }

    @Test fun `today statistics are paged until the end marker`() = runTest {
        val link = FakeLink(ArrayDeque(listOf("STATS_BEGIN:v1", "DAY:20260724", "HYD:500,2000,2,1", "STATS_END")))
        val days = FrostSession(link).readStatistics(FrostSession.StatsMode.TODAY)
        assertEquals(listOf("STATS:TODAY", "STATS:NEXT", "STATS:NEXT", "STATS:NEXT"), link.sent)
        assertEquals(500, days.single().hydMl)
    }

    @Test fun `mac and time commands`() = runTest {
        val link = FakeLink(ArrayDeque(listOf("DEVICE_MAC:AA:BB:CC:DD:EE:FF", "OK:TIME_SET")))
        val s = FrostSession(link)
        assertEquals("AA:BB:CC:DD:EE:FF", s.readMac())
        s.syncTime(java.time.LocalDateTime.of(2026, 7, 4, 9, 5, 3))
        assertEquals("SET 2026-07-04 09:05:03", link.sent.last())
    }

    @Test fun `command builders validate like frost py`() {
        assertEquals("SET VOLUME 20", FrostProtocol.setVolume(20))
        assertThrows(IllegalArgumentException::class.java) { FrostProtocol.setVolume(31) }
        assertEquals("WIFI:SET:Home|pw", FrostProtocol.wifiSet("Home", "pw"))
        assertThrows(IllegalArgumentException::class.java) { FrostProtocol.wifiSet("a|b", "x") }
        assertEquals("STATS:DAY:20260724", FrostProtocol.statsDay("20260724"))
        assertNull(FrostProtocol.validateDeviceName("FROST Office"))
        assertNotNull(FrostProtocol.validateDeviceName("x".repeat(25)))
        assertEquals("AA-BB", FrostProtocol.sanitizeMac("AA:BB"))
    }

    @Test fun `ota and device parsers`() {
        assertEquals(FrostProtocol.OtaInfo("1.2.0", true), FrostProtocol.parseOtaInfo("OTA: version=v1.2 busy=yes"))
        assertTrue(FrostProtocol.compareVersions("1.3.0", "1.2.9") > 0)
        assertEquals(0, FrostProtocol.compareVersions(null, "1.0.0"))
        assertEquals("FROST Office", FrostProtocol.parseDeviceInfo("DEVICE:name=FROST Office,mac=AA:BB")!!.name)
    }
}

class ChallengeDomainTest {
    @Test fun `end date counts scheduled days only`() {
        // Mon 20 Jul 2026, 3 scheduled days on Mon/Wed/Fri → Fri 24 Jul
        assertEquals("2026-07-24", ChallengeRules.computeEndDate("2026-07-20", 3, listOf("mon", "wed", "fri")))
        assertEquals("2026-07-26", ChallengeRules.computeEndDate("2026-07-20", 7))
        assertThrows(IllegalArgumentException::class.java) { ChallengeRules.computeEndDate("2026-07-20", 91) }
    }

    @Test fun `start today requires a future cue`() {
        val t = listOf(TimeOfDay(9, 0))
        assertNotNull(ChallengeRules.scheduleError("2026-07-20", "2026-07-20", t, 9 * 60))
        assertNull(ChallengeRules.scheduleError("2026-07-20", "2026-07-20", t, 8 * 60))
        assertNotNull(ChallengeRules.scheduleError("2026-07-19", "2026-07-20", t, null))
    }

    @Test fun `predefined habit names cannot be challenges`() {
        assertFalse(ChallengeRules.isChallengeableName(" hydration "))
        assertTrue(ChallengeRules.isChallengeableName("Cold shower"))
    }

    @Test fun `ranking uses days then longest streak then earliest completion with ties`() {
        fun s(uid: String, d: Int, l: Int, at: Long?) = Standing(uid, uid, d, 0, l, null, at, 0)
        val r = Ranking.rank(listOf(s("a", 5, 3, 200), s("b", 5, 3, 100), s("c", 6, 1, 500), s("d", 5, 3, 100)))
        assertEquals(listOf("c", "b", "d", "a"), r.map { it.uid })
        assertEquals(listOf(1, 2, 2, 4), r.map { it.rank })
    }

    @Test fun `standing counts current and longest streak inside the window`() {
        val checkins = listOf("2026-07-20", "2026-07-21", "2026-07-23", "2026-07-24", "2026-07-25", "2026-06-01").map { Ranking.Checkin(it, 1) }
        val st = Ranking.calculate("u", "U", checkins, "2026-07-20", "2026-07-31", "2026-07-25")
        assertEquals(5, st.daysCompleted); assertEquals(3, st.currentStreak); assertEquals(3, st.longestStreak)
    }

    @Test fun `device json has one custom event per challenge and rejects duplicates`() {
        val snap = ChallengeHabitSnapshot("h", "Cold shower", listOf(TimeOfDay(7, 0)), listOf("mon"), 60000)
        val json = ChallengeDeviceJson.build(listOf(ChallengeDeviceJson.Input(snap, "2026-07-20", "2026-07-27", "evt1")))
        assertEquals(1, json["reminders"]!!.jsonObject["custom"]!!.jsonObject["events"]!!.jsonArray.size)
        assertThrows(IllegalArgumentException::class.java) {
            ChallengeDeviceJson.build(listOf(ChallengeDeviceJson.Input(snap, "a", "b", "x"), ChallengeDeviceJson.Input(snap, "a", "b", "x")))
        }
    }
}

class HabitDerivationTest {
    private val today = LocalDate.of(2026, 7, 24)
    private val schedule = DeviceSchedule.factoryDefault().copy(
        habitIds = linkedSetOf("water", "stretch", "meds:m1"),
        medication = MedicationSettings(true, 10, 60000, listOf(Medicine("m1", "Iron", doses = listOf(TimeOfDay(8, 0), TimeOfDay(20, 0))))),
    )

    @Test fun `only listed habits are derived with their targets`() {
        val habits = HabitDerivation.derive(schedule)
        assertEquals(listOf("water", "meds:m1", "stretch"), habits.map { it.id })
        assertEquals(2000, habits.first { it.id == "water" }.target)
        assertEquals(2, habits.first { it.id == "meds:m1" }.target)
    }

    @Test fun `progress is clamped to target and hydration uses ml`() {
        val habits = HabitDerivation.derive(schedule)
        val day = DayStats("2026-07-24", hydMl = 3000, medEntries = listOf(AckEntry(1, 1)), strAck = 4)
        assertEquals(2000, HabitDerivation.progress(habits.first { it.id == "water" }, day))
        assertEquals(1, HabitDerivation.progress(habits.first { it.id == "meds:m1" }, day))
        assertEquals(1, HabitDerivation.progress(habits.first { it.id == "stretch" }, day))
    }

    @Test fun `streak counts consecutive completed days ending today`() {
        val stretch = HabitDerivation.derive(schedule).first { it.id == "stretch" }
        val hist = listOf("2026-07-21" to 0, "2026-07-22" to 1, "2026-07-23" to 1, "2026-07-24" to 1)
            .associate { LocalDate.parse(it.first) to DayStats(it.first, strAck = it.second) }
        val s = HabitDerivation.streak(stretch, hist, today)
        assertEquals(3, s.current); assertEquals(3, s.best)
    }
}

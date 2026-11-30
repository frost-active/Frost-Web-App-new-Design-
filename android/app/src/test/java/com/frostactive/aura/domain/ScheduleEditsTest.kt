package com.frostactive.aura.domain

import com.frostactive.aura.domain.model.DateWindow
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.model.Weekday
import com.frostactive.aura.domain.schedule.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class ScheduleEditsTest {
    private val today = LocalDate.of(2026, 7, 20)
    private val base = DeviceSchedule.factoryDefault()

    @Test fun `adding a built-in habit lists and enables it, removing parks it`() {
        val off = base.copy(stretch = base.stretch.copy(enabled = false))
        val added = ScheduleEdits.add(off, "stretch")
        assertTrue("stretch" in added.habitIds); assertTrue(added.stretch.enabled)
        val removed = ScheduleEdits.remove(added, "stretch")
        assertFalse("stretch" in removed.habitIds); assertFalse(removed.stretch.enabled)
    }

    @Test fun `cue times are sorted deduplicated and capped`() {
        val s = ScheduleEdits.setTimes(base, "walk", (0..20).map { TimeOfDay(it, 0) } + TimeOfDay(5, 0))
        assertEquals(ScheduleEdits.MAX_CUES, s.walk.times.size)
        assertEquals(s.walk.times, s.walk.times.sortedBy { it.totalMinutes })
        assertEquals(ScheduleEdits.MED_MAX_DOSES, ScheduleEdits.maxCues("meds:x"))
    }

    @Test fun `last cue cannot be removed and a new cue avoids existing ones`() {
        val one = ScheduleEdits.setTimes(base, "stretch", listOf(TimeOfDay(9, 0)))
        assertEquals(1, ScheduleEdits.removeCue(one, "stretch", TimeOfDay(9, 0)).stretch.times.size)
        val two = ScheduleEdits.addCue(one, "stretch")
        assertEquals(2, two.stretch.times.size)
        assertTrue(two.stretch.times.last().totalMinutes - 9 * 60 >= 30)
    }

    @Test fun `at least one weekday stays selected and streak length survives a weekday change`() {
        var s = ScheduleEdits.setStreakDays(base, "water", 10, today)
        assertEquals(10, ScheduleEdits.streakDaysOf(s, "water"))
        s = ScheduleEdits.setDays(s, "water", setOf(Weekday.MON, Weekday.WED))
        assertEquals(10, ScheduleEdits.streakDaysOf(s, "water"))
        val only = ScheduleEdits.setDays(base, "walk", setOf(Weekday.MON))
        assertSame(only, ScheduleEdits.toggleDay(only, "walk", Weekday.MON))
    }

    @Test fun `streak days are clamped to 1 to 90`() {
        assertEquals(90, ScheduleEdits.streakDaysOf(ScheduleEdits.setStreakDays(base, "eye", 500, today), "eye"))
        assertEquals(1, ScheduleEdits.streakDaysOf(ScheduleEdits.setStreakDays(base, "eye", 0, today), "eye"))
    }

    @Test fun `medicines and custom habits get sequential ids and appear on the list`() {
        val (a, medId) = ScheduleEdits.addMedicine(base, today)
        val (b, medId2) = ScheduleEdits.addMedicine(a, today)
        assertEquals("meds:med_001", medId); assertEquals("meds:med_002", medId2)
        assertTrue(b.medication.enabled && medId2 in b.habitIds)
        val (c, cid) = ScheduleEdits.addCustom(b, LocalTime.of(10, 5))
        assertEquals("custom:custom_001", cid)
        assertEquals(TimeOfDay(11, 0), c.custom.events.single().times.single())
        val (d, cid2) = ScheduleEdits.addCustom(c, LocalTime.of(23, 40))
        assertEquals("Custom 2", d.custom.events.last().label); assertEquals("custom:custom_002", cid2)
        assertEquals(TimeOfDay(23, 30), d.custom.events.last().times.single())
        assertEquals(0, ScheduleEdits.remove(d, "custom:custom_001").custom.events.count { it.id == "custom_001" })
    }

    @Test fun `challenge managed habits are locked until the challenge ends`() {
        val locked = base.copy(custom = CustomSettings(true, listOf(
            CustomHabit("evt", "Cold shower", times = listOf(TimeOfDay(7, 0)), challenge = ChallengeLink("c", "source", "active", null, null)),
        )))
        assertTrue(ScheduleEdits.isLocked(locked, "custom:evt"))
        assertSame(locked, ScheduleEdits.setLabel(locked, "custom:evt", "x"))
        val done = locked.copy(custom = CustomSettings(true, listOf(locked.custom.events[0].copy(challenge = ChallengeLink("c", "source", "completed", null, null)))))
        assertFalse(ScheduleEdits.isLocked(done, "custom:evt"))
    }

    @Test fun `goal rounds to 100 ml and pomodoro values are clamped`() {
        assertEquals(2500, ScheduleEdits.setGoal(base, 2450).goalMl)
        assertEquals(6000, ScheduleEdits.setGoal(base, 9000).goalMl)
        val p = ScheduleEdits.setPomodoro(base, focus = 90, brk = 1, cycles = 20).pomodoro
        assertEquals(Triple(60, 5, 8), Triple(p.focusMin, p.breakMin, p.cycles))
    }

    @Test fun `one-off custom habits drop weekdays and the window`() {
        val (s, id) = ScheduleEdits.addCustom(base, LocalTime.of(9, 0))
        val once = ScheduleEdits.setCustomOneOff(s, id, true, today)
        assertEquals(com.frostactive.aura.domain.schedule.CustomType.ABSOLUTE, once.custom.events.single().type)
        assertEquals(today, once.custom.events.single().date)
        assertTrue(once.custom.events.single().days.isEmpty())
    }

    @Test fun `duration clamps and medicine start date rebuilds the window`() {
        assertEquals(180, ScheduleEdits.durationMinutesOf(ScheduleEdits.setDurationMinutes(base, "eye", 999), "eye"))
        val (s, id) = ScheduleEdits.addMedicine(base, today)
        val moved = ScheduleEdits.setMedicineStart(s, id, LocalDate.of(2026, 8, 3))
        assertEquals(LocalDate.of(2026, 8, 3), ScheduleEdits.windowOf(moved, id)!!.start)
        assertNotNull(DateWindow.default(today, Weekday.ALL))
    }
}

package com.frostactive.aura.domain

import com.frostactive.aura.domain.stats.*
import org.junit.Assert.*
import org.junit.Test

class ReportsTest {
    private val days = listOf(
        DayStats("2026-07-20", hydMl = 2100, eyeAck = 3, eyeMiss = 1, strAck = 1),
        DayStats("2026-07-21", hydMl = 1000, eyeAck = 1, eyeMiss = 3),
    )

    @Test fun `weekly report summarises hydration and adherence`() {
        val r = ReportBuilder.build(StatsRange.WEEK, days, listOf(StatCategory.WATER, StatCategory.EYE, StatCategory.STRETCH), 2000)
        val text = r.asText()
        assertTrue(text.contains("Weekly report"))
        assertTrue(text.contains("Hydration: 3100 ml of 14000 ml (22%)"))
        assertTrue(text.contains("Eye break: 50% (4/8)"))
    }

    @Test fun `empty report explains what to do`() {
        assertTrue(ReportBuilder.build(StatsRange.DAY, emptyList(), emptyList(), null).asText().contains("Sync your FROST Aura"))
    }

    @Test fun `achievements unlock from history`() {
        val a = Achievements.compute(days, 2000, 8, emptyList(), "u").associateBy { it.id }
        assertTrue(a.getValue("first_sip").unlocked); assertTrue(a.getValue("goal_getter").unlocked)
        assertFalse(a.getValue("hydration_week").unlocked)
        assertTrue(a.getValue("streak_7").unlocked); assertFalse(a.getValue("streak_21").unlocked)
        assertEquals(8f / 21f, a.getValue("streak_21").progress, 1e-4f)
        assertFalse(a.getValue("perfect_day").unlocked)   // day 1 had a miss
        assertFalse(a.getValue("champion").unlocked)
    }
}

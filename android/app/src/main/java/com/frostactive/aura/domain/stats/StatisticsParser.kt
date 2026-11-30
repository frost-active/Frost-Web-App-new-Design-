package com.frostactive.aura.domain.stats

import java.time.LocalDate

data class AckEntry(val ack: Int, val miss: Int)

/** One day of device statistics (`devices/{mac}/statistics/{date}`), same field names as the web app. */
data class DayStats(
    val date: String,
    val deviceDate: String = date,
    val hydMl: Int = 0,
    val hydGoalMl: Int = 0,
    val hydAck: Int = 0,
    val hydMiss: Int = 0,
    val strAck: Int = 0, val strMiss: Int = 0,
    val eyeAck: Int = 0, val eyeMiss: Int = 0,
    val walkAck: Int = 0, val walkMiss: Int = 0,
    val meditAck: Int = 0, val meditMiss: Int = 0,
    val medAck: Int = 0, val medMiss: Int = 0,
    val custAck: Int = 0, val custMiss: Int = 0,
    val medEntries: List<AckEntry> = emptyList(),
    val custEntries: List<AckEntry> = emptyList(),
) {
    val localDate: LocalDate? get() = runCatching { LocalDate.parse(date) }.getOrNull()
}

/** Firestore field names – identical to the web app's `DeviceStatistics`. */
object StatField {
    const val HYD_ML = "hyd_ml"; const val HYD_GOAL = "hyd_goal_ml"; const val HYD_ACK = "hyd_ack"; const val HYD_MISS = "hyd_miss"
    const val STR_ACK = "str_ack"; const val STR_MISS = "str_miss"
    const val EYE_ACK = "eye_ack"; const val EYE_MISS = "eye_miss"
    const val WALK_ACK = "walk_ack"; const val WALK_MISS = "walk_miss"
    const val MEDIT_ACK = "medit_ack"; const val MEDIT_MISS = "medit_miss"
    const val MED_ACK = "med_ack"; const val MED_MISS = "med_miss"
    const val CUST_ACK = "cust_ack"; const val CUST_MISS = "cust_miss"
    const val MED_ENTRIES = "medEntries"; const val CUST_ENTRIES = "custEntries"
}

/**
 * Port of `parseStatisticsLines` (StatisticsSync.tsx). Accepts the firmware's line protocol:
 * `DAY:`, `HYD:`, `STR:`, `EYE:`, `WALK:`, `MEDIT:`, `MED:`, `CUSTOM:` with positional or `key=value` payloads.
 */
object StatisticsParser {
    private val MARKERS = Regex("^(DAY|HYD|STR|EYE|WALK|MEDIT|MED|CUSTOM)\\b", RegexOption.IGNORE_CASE)
    private val SKIP = Regex("^(STATS_BEGIN|STATS_END|HISTORY_END|DAY_END)")
    private val LEADING_SEP = Regex("^\\s*[:=,|]\\s*")
    private val NAMED = Regex("(?:^|[\\s,;|])([a-z]+)\\s*[:=]\\s*(-?\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("-?\\d+(?:\\.\\d+)?")
    private val COMPACT_DATE = Regex("^(\\d{4})(\\d{2})(\\d{2})$")
    private val ISO = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    private sealed interface Values {
        data class Named(val map: Map<String, Double>) : Values
        data class Positional(val list: List<Double>) : Values
    }

    fun normalizeDate(value: String): String {
        val compact = value.trim().replace(COMPACT_DATE, "$1-$2-$3")
        return if (ISO.matches(compact)) compact else ""
    }

    private fun values(payload: String): Values {
        val named = LinkedHashMap<String, Double>()
        NAMED.findAll(payload).forEach { m ->
            val key = m.groupValues[1].lowercase()
            if (key in setOf("ml", "goal", "ack", "miss", "value")) named[key] = m.groupValues[2].toDoubleOrNull() ?: 0.0
        }
        if (named.isNotEmpty()) return Values.Named(named)
        return Values.Positional(NUMBER.findAll(payload).map { it.value.toDoubleOrNull() ?: 0.0 }.toList())
    }

    private fun Double?.i(): Int = (this ?: 0.0).let { if (it.isFinite()) it.toInt() else 0 }

    fun parse(lines: List<String>): List<DayStats> {
        val output = LinkedHashMap<String, DayStats>()
        var current: String? = null
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty() || SKIP.containsMatchIn(line)) {
                if (line == "DAY_END") current = null
                continue
            }
            val match = MARKERS.find(line) ?: continue
            val marker = match.groupValues[1].uppercase()
            val payload = line.substring(match.value.length).replace(LEADING_SEP, "").trim()

            if (marker == "DAY") {
                val date = normalizeDate(payload)
                if (date.isEmpty()) { current = null; continue }
                val existing = output[date] ?: DayStats(date)
                output[date] = existing.copy(deviceDate = payload)
                current = date
                continue
            }
            val key = current ?: continue
            val v = values(payload)
            var d = output.getValue(key)

            fun ackMiss(): Pair<Int, Int> = when (v) {
                is Values.Named -> v.map["ack"].i() to v.map["miss"].i()
                is Values.Positional -> v.list.getOrNull(0).i() to v.list.getOrNull(1).i()
            }
            d = when (marker) {
                "HYD" -> when {
                    v is Values.Named -> d.copy(
                        hydMl = (v.map["ml"] ?: v.map["value"]).i(), hydGoalMl = v.map["goal"].i(),
                        hydAck = v.map["ack"].i(), hydMiss = v.map["miss"].i(),
                    )
                    v is Values.Positional && v.list.size >= 4 -> d.copy(
                        hydMl = v.list[0].i(), hydGoalMl = v.list[1].i(), hydAck = v.list[2].i(), hydMiss = v.list[3].i(),
                    )
                    v is Values.Positional && v.list.size >= 3 -> d.copy(
                        hydMl = v.list[0].i(), hydGoalMl = 0, hydAck = v.list[1].i(), hydMiss = v.list[2].i(),
                    )
                    else -> d
                }
                "STR" -> ackMiss().let { (a, m) -> d.copy(strAck = a, strMiss = m) }
                "EYE" -> ackMiss().let { (a, m) -> d.copy(eyeAck = a, eyeMiss = m) }
                "WALK" -> ackMiss().let { (a, m) -> d.copy(walkAck = a, walkMiss = m) }
                "MEDIT" -> ackMiss().let { (a, m) -> d.copy(meditAck = a, meditMiss = m) }
                "MED" -> {
                    val (a, m) = ackMiss()
                    val entries = d.medEntries + AckEntry(a, m)
                    d.copy(medEntries = entries, medAck = entries.sumOf { it.ack }, medMiss = entries.sumOf { it.miss })
                }
                "CUSTOM" -> {
                    val (a, m) = ackMiss()
                    val entries = d.custEntries + AckEntry(a, m)
                    d.copy(custEntries = entries, custAck = entries.sumOf { it.ack }, custMiss = entries.sumOf { it.miss })
                }
                else -> d
            }
            output[key] = d
        }
        return output.values.toList()
    }
}

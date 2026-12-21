package com.frostactive.aura.domain.assistant

import com.frostactive.aura.domain.schedule.DeviceJsonBuilder
import com.frostactive.aura.domain.schedule.DeviceSchedule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Aura, the AI schedule assistant — port of `src/components/configure/aiHabitConfig.ts` (`HabitScheduler`).
 *
 * Aura sends the user's sentence plus the current device JSON to the habit-scheduler service
 * (`BuildConfig.AURA_AI_URL`, the same endpoint the web app uses), and the service answers with either a
 * follow-up question or a whole new configuration. This class keeps the conversation state (pending
 * follow-ups, requested streak / active days) and narrows the returned configuration down to the habit
 * the user actually asked about, exactly like the web client. Nothing here touches Android, so it is unit-tested.
 */

data class AuraTime(val h: Int, val m: Int) {
    val minutes: Int get() = h * 60 + m
}

data class AiHabit(
    val label: String,
    val times: List<AuraTime>,
    /** `mon`..`sun`, Monday first; empty = every day */
    val days: List<String>,
    val startDate: String?,
    val endDate: String?,
    val enabled: Boolean,
    val streakDays: Int,
)

data class AiHabitChanges(val added: List<AiHabit>, val updated: List<AiHabit>, val removed: List<AiHabit>) {
    val changed: List<AiHabit> get() = added + updated
}

sealed interface AuraResult {
    data object Empty : AuraResult
    data class Question(val reply: String, val logs: List<String> = emptyList()) : AuraResult
    data class Error(val kind: String, val message: String, val logs: List<String> = emptyList()) : AuraResult
    data class Scheduled(
        /** true while the service still has a follow-up question (`partial` on the web) */
        val partial: Boolean,
        val reply: String?,
        val configuration: JsonObject,
        val habits: List<AiHabit>,
        val changes: AiHabitChanges,
        val changedCategories: List<String>,
        val requestedStreakDays: Int?,
        val requestedActiveDays: List<String>?,
        val summary: List<String>,
        val notes: List<String>,
        val invalid: List<String>,
        val logs: List<String>,
    ) : AuraResult
}

data class AuraHttpResponse(val status: Int, val body: String) {
    val ok: Boolean get() = status in 200..299
}

/** Posts a JSON body and returns the raw response. Throws [IOException] on network failure. */
fun interface AuraTransport {
    suspend fun post(url: String, jsonBody: String): AuraHttpResponse
}

class AuraScheduler(
    private val apiUrl: String,
    private val transport: AuraTransport,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    initialConfiguration: JsonObject = DeviceJsonBuilder.build(DeviceSchedule.factoryDefault(), LocalDate.now()),
) {
    private var config: JsonObject = initialConfiguration
    private var pending: JsonElement? = null
    private var pendingCategories: Set<String> = emptySet()
    private var pendingStreakDays: Int? = null
    private var pendingActiveDays: List<String>? = null
    private var pendingText = ""
    private val streakOverrides = HashMap<String, Int>()

    var isBusy: Boolean = false
        private set

    val habits: List<AiHabit>
        get() = AuraText.getHabits(config).map { h -> h.copy(streakDays = streakOverrides[h.label.lowercase()] ?: h.streakDays) }

    /** The latest app schedule, as device JSON — the service edits this, so call it before every [send]. */
    fun setConfiguration(configuration: JsonObject) { config = configuration }

    suspend fun send(rawText: String): AuraResult {
        val text = rawText.trim()
        if (text.isEmpty()) return AuraResult.Empty
        if (isBusy) return AuraResult.Error("busy", "Still working on your last message.")

        isBusy = true
        val previousHabits = habits
        val previousConfig = config
        val body = buildJsonObject {
            put("text", text)
            put("current_config", config)
            pending?.let { put("pending", it) }
        }.toString()

        val response: AuraHttpResponse? = try {
            withTimeoutOrNull(timeoutMs) { transport.post(apiUrl, body) }
        } catch (e: CancellationException) {
            isBusy = false
            throw e
        } catch (e: SocketTimeoutException) {
            null
        } catch (e: Exception) {
            isBusy = false
            return AuraResult.Error("network", "Could not connect to the habit scheduler at $apiUrl. Check your network and confirm the scheduler is online.")
        }
        isBusy = false
        if (response == null) {
            return AuraResult.Error("timeout", "The scheduler at $apiUrl took too long to respond. Please try again.")
        }

        // JSON.parse, falling back to the raw text
        val parsed: JsonElement? = try { Json.parseToJsonElement(response.body) } catch (e: Exception) { null }
        val payloadText: String? = when {
            parsed == null -> response.body
            parsed is JsonPrimitive && parsed.isString -> parsed.content
            else -> null
        }
        if (!response.ok && !payloadText.isNullOrBlank()) {
            return AuraResult.Error("backend", "The scheduler rejected the request (HTTP ${response.status}): ${payloadText.trim()}")
        }
        if (response.ok && !payloadText.isNullOrBlank()) {
            return AuraResult.Question(payloadText.trim())
        }
        val result = parsed as? JsonObject
            ?: return AuraResult.Error("parse", "The scheduler returned an invalid response. Please try again.")

        val logs = result["logs"].strings()
        if (!response.ok || AuraText.truthy(result["error"])) {
            return AuraResult.Error(
                "backend",
                "The scheduler rejected the request (HTTP ${response.status}): ${responseError(result, response.body)}",
                logs,
            )
        }

        val backendReply = responseMessage(result)
        val data = result["data"]
        if (backendReply != null && !AuraText.truthy(data)) {
            pending = if (AuraText.truthy(result["needs_input"]) && AuraText.truthy(result["pending"])) result["pending"] else null
            val categories = AuraText.mentionedCategories(text, previousConfig)
            if (categories.isNotEmpty()) pendingCategories = categories
            AuraText.requestedStreakDays(text)?.let { pendingStreakDays = it }
            AuraText.requestedActiveDays(text)?.let { pendingActiveDays = it }
            pendingText = "$pendingText $text".trim()
            if (pending == null) clearPending()
            return AuraResult.Question(backendReply, logs)
        }
        if (data !is JsonObject) {
            return AuraResult.Error("parse", "The scheduler did not return a habit schedule. Please try again.", logs)
        }
        pending = if (AuraText.truthy(result["needs_input"]) && backendReply != null && AuraText.truthy(result["pending"])) result["pending"] else null
        val intentText = "$pendingText $text".trim()
        val currentIntent = AuraText.mentionedCategories(text, previousConfig)
        val mentioned = if (currentIntent.isNotEmpty()) currentIntent else pendingCategories
        val activeDays = AuraText.requestedActiveDays(text) ?: pendingActiveDays
        var schedulerConfig: JsonObject = AuraText.removeUnrequestedMedicationTemplate(data, intentText)
        val responseChanged = AuraText.changedCategories(previousConfig, schedulerConfig)
        if ("meds" in mentioned || "meds" in responseChanged) {
            schedulerConfig = AuraText.applyMedicationSummaryDays(schedulerConfig, result["summary"].strings() + listOfNotNull(backendReply))
        }
        val beforeApply = AuraText.changedCategories(previousConfig, schedulerConfig)
        val dayTarget = mentioned.firstOrNull() ?: if ("custom" in beforeApply) "custom" else null
        config = if (activeDays != null && dayTarget != null) {
            AuraText.configForDays(schedulerConfig, dayTarget, activeDays, previousConfig, intentText)
        } else schedulerConfig
        val requestedDays = AuraText.requestedStreakDays(text) ?: pendingStreakDays
        val changed = AuraText.changedCategories(previousConfig, config)
        val selected = if (mentioned.isNotEmpty()) changed.filter { it in mentioned } else changed.filter { it == "custom" }
        val stillAsking = AuraText.truthy(result["needs_input"]) && backendReply != null
        val rawChanges = AuraText.diffHabits(previousHabits, AuraText.getHabits(config))
        val habitChanges = if ("custom" in selected) AuraText.changesForRequestedCustomHabit(rawChanges, intentText) else rawChanges
        if (requestedDays != null) {
            val changedHabits = habitChanges.changed
            if (changedHabits.size == 1) streakOverrides[changedHabits[0].label.lowercase()] = requestedDays
        }
        if (!stillAsking) clearPending() else {
            if (currentIntent.isNotEmpty()) pendingCategories = currentIntent
            AuraText.requestedStreakDays(text)?.let { pendingStreakDays = it }
            AuraText.requestedActiveDays(text)?.let { pendingActiveDays = it }
            pendingText = intentText
        }
        val currentHabits = habits
        val finalChanges = AuraText.diffHabits(previousHabits, currentHabits)
        val applied = if ("custom" in selected) AuraText.changesForRequestedCustomHabit(finalChanges, intentText) else finalChanges
        return AuraResult.Scheduled(
            partial = stillAsking,
            reply = backendReply,
            configuration = config,
            habits = currentHabits,
            changes = applied,
            changedCategories = selected,
            requestedStreakDays = requestedDays,
            requestedActiveDays = activeDays,
            summary = result["summary"].strings(),
            notes = result["notes"].strings(),
            invalid = (result["invalid"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.get("reason").stringOrNull()?.takeIf { r -> r.isNotEmpty() } },
            logs = logs,
        )
    }

    private fun clearPending() {
        pendingCategories = emptySet()
        pendingStreakDays = null
        pendingActiveDays = null
        pendingText = ""
    }

    private fun responseMessage(result: JsonObject): String? =
        listOf("reply", "message", "detail").firstNotNullOfOrNull { k -> result[k].stringOrNull()?.trim()?.takeIf { it.isNotEmpty() } }

    private fun responseError(result: JsonObject, raw: String): String {
        val messages = listOf("error", "message", "detail", "reply")
            .mapNotNull { k -> result[k].stringOrNull()?.trim()?.takeIf { it.isNotEmpty() } }
            .distinct()
        if (messages.isNotEmpty()) return messages.joinToString(" ")
        return raw.trim().ifEmpty { result.toString() }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 45_000L
    }
}

internal fun JsonElement?.stringOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonElement?.strings(): List<String> = (this as? JsonArray).orEmpty().mapNotNull { it.stringOrNull() }

/** The text heuristics and JSON helpers of `aiHabitConfig.ts`, kept as close to the original as Kotlin allows. */
internal object AuraText {
    val ALL_DAYS = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
    private const val OPEN_ENDED_DAYS = 360
    private val WEEKDAYS = listOf("mon", "tue", "wed", "thu", "fri")
    private val WEEKEND = listOf("sat", "sun")

    // ---- JS-like value helpers ---------------------------------------------------------------------

    fun truthy(e: JsonElement?): Boolean = when (e) {
        null, JsonNull -> false
        is JsonPrimitive -> when {
            e.isString -> e.content.isNotEmpty()
            e.booleanOrNull != null -> e.boolean
            else -> e.doubleOrNull?.let { it != 0.0 && !it.isNaN() } ?: true
        }
        else -> true
    }

    /** `canonical()` from the web: key-sorted JSON with JS number formatting, so `8` and `8.0` compare equal. */
    fun canonical(e: JsonElement?): String = when (e) {
        null -> "undefined"
        JsonNull -> "null"
        is JsonArray -> e.joinToString(",", "[", "]") { canonical(it) }
        is JsonObject -> e.entries.sortedBy { it.key }.joinToString(",", "{", "}") { "${JsonPrimitive(it.key)}:${canonical(it.value)}" }
        is JsonPrimitive -> when {
            e.isString -> e.toString()
            e.booleanOrNull != null -> e.content
            else -> e.doubleOrNull?.let { d -> if (d == Math.floor(d) && kotlin.math.abs(d) < 1e15) d.toLong().toString() else d.toString() } ?: e.content
        }
    }

    private fun escape(s: String) = Regex.escape(s)
    private fun wordIn(label: String, text: String, ignoreCase: Boolean): Boolean {
        val pattern = "(^|[^a-z0-9])${escape(label)}($|[^a-z0-9])"
        return Regex(pattern, if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()).containsMatchIn(text)
    }

    private val JsonElement?.o: JsonObject? get() = this as? JsonObject
    private fun JsonObject.with(key: String, value: JsonElement): JsonObject = JsonObject(this + (key to value))

    // ---- habits ------------------------------------------------------------------------------------

    private fun toHM(v: JsonElement?): AuraTime? {
        if (v == null || v is JsonNull) return null
        val h: Double?; val m: Double?
        if (v is JsonObject) {
            h = num(v["h"]); m = if (v["m"] == null || v["m"] is JsonNull) 0.0 else num(v["m"])
        } else {
            val s = (v as? JsonPrimitive)?.content ?: return null
            if (s.isEmpty()) return null
            val parts = s.split(":")
            h = parts[0].trim().let { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() }
            m = parts.getOrNull(1)?.trim()?.let { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() } ?: 0.0
        }
        if (h == null || m == null || h != Math.floor(h) || m != Math.floor(m)) return null
        val hi = h.toInt(); val mi = m.toInt()
        return if (hi in 0..23 && mi in 0..59) AuraTime(hi, mi) else null
    }

    private fun num(e: JsonElement?): Double? {
        val p = e as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        if (p.booleanOrNull != null && !p.isString) return if (p.boolean) 1.0 else 0.0
        return if (p.isString) p.content.trim().let { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() } else p.doubleOrNull
    }

    fun normalizeDays(days: JsonElement?): List<String> {
        val arr = days as? JsonArray ?: return emptyList()
        val set = arr.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.lowercase()?.take(3) }.filter { it in ALL_DAYS }.toSet()
        return if (set.size == 7) emptyList() else ALL_DAYS.filter { it in set }
    }

    fun parseDate(value: String?): LocalDate? {
        if (value == null || !Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(value)) return null
        return try { LocalDate.parse(value) } catch (e: Exception) { null }
    }

    private fun countStreakDays(start: String?, end: String?, days: List<String>): Int {
        val from = parseDate(start); val through = parseDate(end)
        if (from == null || through == null || through.isBefore(from) || ChronoUnit.DAYS.between(from, through) >= OPEN_ENDED_DAYS) return 21
        val active = days.ifEmpty { ALL_DAYS }
        var count = 0
        var d: LocalDate = from
        while (!d.isAfter(through)) {
            if (ALL_DAYS[d.dayOfWeek.value - 1] in active) count++
            if (count >= 90) return 90
            d = d.plusDays(1)
        }
        return maxOf(1, count)
    }

    fun normalizeHabit(value: JsonElement?): AiHabit {
        val e = value.o ?: JsonObject(emptyMap())
        val timesNode = e["times"]
        val raw: List<JsonElement> = when {
            timesNode is JsonArray -> timesNode
            timesNode != null && timesNode !is JsonNull -> listOf(timesNode)
            e["h"] != null && e["h"] !is JsonNull -> listOf(buildJsonObject { put("h", e["h"]!!); put("m", e["m"]?.takeIf { it !is JsonNull } ?: JsonPrimitive(0)) })
            else -> emptyList()
        }
        val times = raw.mapNotNull(::toHM).sortedBy { it.minutes }
        val days = normalizeDays(e["days"])
        val start = e["start_date"].stringOrNull()?.takeIf { parseDate(it) != null }
        val end = e["end_date"].stringOrNull()?.takeIf { parseDate(it) != null }
        val explicit = num(e["streak_days"])
        val label = (e["label"] as? JsonPrimitive)?.takeIf { truthy(it) }?.content?.trim().orEmpty().ifEmpty { "Habit" }
        return AiHabit(
            label = label,
            times = times,
            days = days,
            startDate = start,
            endDate = end,
            enabled = !(e["enabled"] is JsonPrimitive && (e["enabled"] as JsonPrimitive).booleanOrNull == false && !(e["enabled"] as JsonPrimitive).isString),
            streakDays = if (explicit != null && explicit == Math.floor(explicit) && explicit > 0) minOf(explicit.toInt(), 90) else countStreakDays(start, end, days),
        )
    }

    fun getHabits(config: JsonElement?): List<AiHabit> {
        val custom = config.o?.get("reminders").o?.get("custom").o ?: return emptyList()
        if ((custom["enabled"] as? JsonPrimitive)?.booleanOrNull == false) return emptyList()
        val events = custom["events"] as? JsonArray ?: return emptyList()
        return events.map(::normalizeHabit).filter { it.enabled && it.times.isNotEmpty() }
    }

    private fun signature(h: AiHabit) = listOf(h.times, h.days, h.startDate, h.endDate, h.enabled, h.streakDays).toString()

    fun diffHabits(before: List<AiHabit>, after: List<AiHabit>): AiHabitChanges {
        val previous = LinkedHashMap<String, AiHabit>().apply { before.forEach { put(it.label.lowercase(), it) } }
        val next = LinkedHashMap<String, AiHabit>().apply { after.forEach { put(it.label.lowercase(), it) } }
        val added = mutableListOf<AiHabit>(); val updated = mutableListOf<AiHabit>(); val removed = mutableListOf<AiHabit>()
        next.forEach { (k, h) ->
            val old = previous[k]
            if (old == null) added += h else if (signature(old) != signature(h)) updated += h
        }
        previous.forEach { (k, h) -> if (k !in next) removed += h }
        return AiHabitChanges(added, updated, removed)
    }

    fun changesForRequestedCustomHabit(changes: AiHabitChanges, text: String): AiHabitChanges {
        val candidates = changes.changed
        val normalized = text.lowercase()
        val named = candidates.filter { h -> h.label.trim().lowercase().let { it.length > 1 && wordIn(it, normalized, false) } }
        val selected = when {
            named.size == 1 -> named
            changes.added.size == 1 -> changes.added
            candidates.size == 1 -> candidates
            else -> emptyList()
        }
        return AiHabitChanges(selected.filter { it in changes.added }, selected.filter { it in changes.updated }, changes.removed)
    }

    // ---- categories ----------------------------------------------------------------------------------

    fun changedCategories(before: JsonElement?, after: JsonElement?): List<String> {
        val oldR = before.o?.get("reminders").o ?: JsonObject(emptyMap())
        val newR = after.o?.get("reminders").o ?: JsonObject(emptyMap())
        val oldA = before.o?.get("audio").o ?: JsonObject(emptyMap())
        val newA = after.o?.get("audio").o ?: JsonObject(emptyMap())
        val out = mutableListOf<String>()
        fun cmp(key: String, a: JsonElement?, b: JsonElement?) { if (canonical(a) != canonical(b)) out += key }
        cmp("water", oldR["hydration"], newR["hydration"])
        cmp("meds", oldR["medication"], newR["medication"])
        cmp("eye", oldR["eye"], newR["eye"])
        cmp("stretch", oldR["stretch"], newR["stretch"])
        cmp("walk", oldR["walk"], newR["walk"])
        cmp("meditation", oldR["meditation"], newR["meditation"])
        cmp("custom", oldR["custom"], newR["custom"])
        cmp("clean", oldR["bottle_clean"]?.takeIf { it !is JsonNull } ?: before.o?.get("bottle_clean"),
            newR["bottle_clean"]?.takeIf { it !is JsonNull } ?: after.o?.get("bottle_clean"))
        cmp("healing", JsonArray(listOf(oldA["healing"] ?: JsonNull, oldA["healing_schedules"] ?: JsonNull)),
            JsonArray(listOf(newA["healing"] ?: JsonNull, newA["healing_schedules"] ?: JsonNull)))
        cmp("pomodoro", before.o?.get("pomodoro"), after.o?.get("pomodoro"))
        return out
    }

    private val ALIASES: List<Pair<String, List<String>>> = listOf(
        "water" to listOf("water", "hydration", "drink"),
        "meds" to listOf("medication", "medicine", "meds", "pill", "pills"),
        "eye" to listOf("eye break", "eye breaks", "screen break"),
        "stretch" to listOf("stretch", "stretching"),
        "walk" to listOf("walk", "walking"),
        "meditation" to listOf("meditation", "meditate", "mindfulness"),
        "custom" to listOf("custom habit"),
        "clean" to listOf("bottle clean", "clean bottle", "bottle cleaning"),
        "healing" to listOf("healing"),
        "pomodoro" to listOf("pomodoro"),
    )

    fun mentionedCategories(text: String, config: JsonElement?): Set<String> {
        if (Regex("\\b(custom habit|new habit named|habit named|habit called)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) return setOf("custom")
        val lower = text.lowercase()
        val first = ALIASES.flatMap { (cat, terms) ->
            terms.mapNotNull { term -> Regex("(^|[^a-z])${escape(term)}($|[^a-z])").find(lower)?.let { cat to it.range.first } }
        }.minByOrNull { it.second }   // stable: earliest index, ties keep declaration order
        if (first != null) return setOf(first.first)
        val events = config.o?.get("reminders").o?.get("custom").o?.get("events") as? JsonArray ?: JsonArray(emptyList())
        val named = events.any { ev ->
            val label = (ev.o?.get("label") as? JsonPrimitive)?.takeIf { truthy(it) }?.content?.trim()?.lowercase().orEmpty()
            label.length > 1 && wordIn(label, lower, false)
        }
        return if (named || Regex("\\bhabit\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) setOf("custom") else emptySet()
    }

    // ---- weekdays & streaks --------------------------------------------------------------------------

    private val WEEKDAY_ALIASES = mapOf(
        "monday" to "mon", "mondays" to "mon", "mon" to "mon",
        "tuesday" to "tue", "tuesdays" to "tue", "tue" to "tue", "tues" to "tue",
        "wednesday" to "wed", "wednesdays" to "wed", "wed" to "wed",
        "thursday" to "thu", "thursdays" to "thu", "thu" to "thu", "thur" to "thu", "thurs" to "thu",
        "friday" to "fri", "fridays" to "fri", "fri" to "fri",
        "saturday" to "sat", "saturdays" to "sat", "sat" to "sat",
        "sunday" to "sun", "sundays" to "sun", "sun" to "sun",
    )
    private val FULL_NAMES = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")

    /** Exact alias, or a full day name with one typo (insert / delete / substitute). */
    fun weekdayForName(name: String): String? {
        val n = name.lowercase()
        WEEKDAY_ALIASES[n]?.let { return it }
        if (n.length < 5) return null
        val near = FULL_NAMES.firstOrNull { c ->
            if (kotlin.math.abs(c.length - n.length) > 1) return@firstOrNull false
            var l = 0; var r = 0; var diff = 0
            while (l < c.length && r < n.length) {
                if (c[l] == n[r]) { l++; r++; continue }
                diff++
                if (diff > 1) return@firstOrNull false
                when {
                    c.length > n.length -> l++
                    n.length > c.length -> r++
                    else -> { l++; r++ }
                }
            }
            diff + (if (l < c.length || r < n.length) 1 else 0) <= 1
        }
        return near?.let { WEEKDAY_ALIASES[it] }
    }

    fun requestedActiveDays(text: String): List<String>? {
        val t = text.lowercase()
        val selected = LinkedHashSet<String>()
        if (Regex("\\b(every day|all days|daily)\\b").containsMatchIn(t)) selected += ALL_DAYS
        else {
            if (Regex("\\bweekdays?\\b").containsMatchIn(t)) selected += WEEKDAYS
            if (Regex("\\bweekends?\\b").containsMatchIn(t)) selected += WEEKEND
        }
        Regex("\\b([a-z]+)\\s*(?:to|through|[-–—])\\s*([a-z]+)\\b").findAll(t).forEach { m ->
            val start = ALL_DAYS.indexOf(weekdayForName(m.groupValues[1]) ?: "")
            val end = ALL_DAYS.indexOf(weekdayForName(m.groupValues[2]) ?: "")
            if (start >= 0 && end >= 0) {
                var i = start
                while (true) { selected += ALL_DAYS[i]; if (i == end) break; i = (i + 1) % 7 }
            }
        }
        val excluded = Regex("\\b(?:except|excluding|but not)\\b([\\s\\S]*)").find(t)?.groupValues?.get(1)
        if (excluded != null) {
            Regex("\\b([a-z]+)\\b").findAll(excluded).forEach { m -> weekdayForName(m.groupValues[1])?.let { selected -= it } }
            if (Regex("\\bweekdays?\\b").containsMatchIn(excluded)) selected -= WEEKDAYS.toSet()
            if (Regex("\\bweekends?\\b").containsMatchIn(excluded)) selected -= WEEKEND.toSet()
        } else {
            Regex("\\b([a-z]+)\\b").findAll(t).forEach { m -> weekdayForName(m.groupValues[1])?.let { selected += it } }
        }
        if (selected.isEmpty()) return null
        return ALL_DAYS.filter { it in selected }
    }

    fun requestedStreakDays(text: String): Int? {
        val m = Regex(
            "\\b(\\d{1,3})\\s*-?\\s*days?\\s+(?:long\\s+)?streak\\b|\\bstreak(?:\\s+(?:length|days?))?\\s*(?:(?:of|for|is|should be|goal(?: of)?|to)\\s*)?(?::|=)?\\s*(\\d{1,3})(?:\\s+days?)?\\b",
            RegexOption.IGNORE_CASE,
        ).find(text) ?: return null
        val days = (m.groups[1]?.value ?: m.groups[2]?.value)?.toIntOrNull() ?: return null
        return if (days > 0) minOf(days, 90) else null
    }

    fun summaryWeekdays(text: String): List<String>? {
        for (segment in text.split(Regex("[·•|]"))) {
            val names = segment.trim().split(Regex("\\s*(?:,|&|\\band\\b)\\s*", RegexOption.IGNORE_CASE))
            if (names.isEmpty() || names.any { it.lowercase() !in WEEKDAY_ALIASES }) continue
            val set = names.map { WEEKDAY_ALIASES.getValue(it.lowercase()) }.toSet()
            return ALL_DAYS.filter { it in set }
        }
        return null
    }

    // ---- medication ------------------------------------------------------------------------------------

    private fun medicationLabel(v: JsonElement?): String {
        val o = v.o ?: return ""
        val l = o["label"]?.takeIf { it !is JsonNull } ?: o["name"]?.takeIf { it !is JsonNull } ?: return ""
        return ((l as? JsonPrimitive)?.content ?: l.toString()).trim()
    }

    private fun medicationLabelInText(label: String, text: String) = label.isNotEmpty() && wordIn(label, text, true)

    private fun withMedicines(config: JsonObject, medicines: List<JsonElement>): JsonObject {
        val reminders = config["reminders"].o!!
        val medication = reminders["medication"].o!!
        return config.with("reminders", reminders.with("medication", medication.with("medicines", JsonArray(medicines))))
    }

    private fun medicines(config: JsonObject): JsonArray? = config["reminders"].o?.get("medication").o?.get("medicines") as? JsonArray

    fun applyMedicationSummaryDays(config: JsonObject, summaries: List<String>): JsonObject {
        val meds = medicines(config)?.toMutableList() ?: return config
        var changed = false
        for (summary in summaries) {
            val prefix = Regex("^\\s*[-*•]?\\s*(?:medication|medicine|meds?)\\s+(.+?)\\s*:", RegexOption.IGNORE_CASE).find(summary)
            val days = summaryWeekdays(summary)
            if (prefix == null || days == null) continue
            val label = prefix.groupValues[1].trim().replace(Regex("^['\"]|['\"]$"), "")
            val matches = meds.withIndex().filter { medicationLabel(it.value).lowercase() == label.lowercase() }
            if (matches.size != 1) continue
            val (i, med) = matches[0]
            val o = med.o ?: continue
            val next = JsonArray(days.map { JsonPrimitive(it) })
            if (canonical(o["days"]) != canonical(next)) { meds[i] = o.with("days", next); changed = true }
        }
        return if (changed) withMedicines(config, meds) else config
    }

    fun removeUnrequestedMedicationTemplate(config: JsonObject, text: String): JsonObject {
        val meds = medicines(config) ?: return config
        if (meds.size < 2 || medicationLabelInText("Take Pill", text)) return config
        val without = meds.filter { medicationLabel(it).lowercase() != "take pill" }
        return if (without.size == meds.size) config else withMedicines(config, without)
    }

    // ---- active days -------------------------------------------------------------------------------------

    private val SECTION = mapOf("water" to "hydration", "meds" to "medication", "eye" to "eye", "stretch" to "stretch", "walk" to "walk", "meditation" to "meditation")

    fun configForDays(config: JsonObject, category: String, days: List<String>, previousConfig: JsonElement?, intentText: String): JsonObject {
        val reminders = config["reminders"].o ?: return config
        val dayArray = JsonArray(days.map { JsonPrimitive(it) })
        fun assign(e: JsonElement): JsonElement = e.o?.with("days", dayArray) ?: e
        SECTION[category]?.let { key ->
            val section = reminders[key] ?: return config
            if (category == "meds" && section is JsonObject) {
                val meds = section["medicines"] as? JsonArray ?: return config
                val named = meds.indices.filter { medicationLabelInText(medicationLabel(meds[it]), intentText) }.toSet()
                val targets = if (named.isNotEmpty()) named else meds.indices.toSet()
                val next = JsonArray(meds.mapIndexed { i, m -> if (i in targets) assign(m) else m })
                return config.with("reminders", reminders.with(key, section.with("medicines", next)))
            }
            return config.with("reminders", reminders.with(key, assign(section)))
        }
        if (category == "healing") {
            val audio = config["audio"].o ?: return config
            val schedules = audio["healing_schedules"] as? JsonArray ?: return config
            return config.with("audio", audio.with("healing_schedules", JsonArray(schedules.map(::assign))))
        }
        if (category == "custom") {
            val custom = reminders["custom"].o ?: return config
            val events = custom["events"] as? JsonArray ?: return config
            val before = previousConfig.o?.get("reminders").o?.get("custom").o?.get("events") as? JsonArray ?: JsonArray(emptyList())
            fun key(e: JsonElement): String = e.o?.let { o -> (o["id"]?.takeIf { it !is JsonNull } ?: o["label"]?.takeIf { it !is JsonNull })?.let { (it as? JsonPrimitive)?.content ?: it.toString() } } ?: ""
            val oldById = before.associate { key(it) to canonical(it.o ?: JsonObject(emptyMap())) }
            val mentioned = events.indices.filter { i ->
                val label = (events[i].o?.get("label") as? JsonPrimitive)?.takeIf { truthy(it) }?.content?.trim().orEmpty()
                label.length > 1 && wordIn(label, intentText, true)
            }
            val changedEvents = events.indices.filter { i -> oldById[key(events[i])] != canonical(events[i].o ?: JsonObject(emptyMap())) }
            val targets = when {
                mentioned.isNotEmpty() -> mentioned
                changedEvents.isNotEmpty() -> changedEvents
                events.size == 1 -> listOf(0)
                else -> emptyList()
            }.toSet()
            val next = JsonArray(events.mapIndexed { i, e -> if (i in targets) assign(e) else e })
            return config.with("reminders", reminders.with("custom", custom.with("events", next)))
        }
        return config
    }
}

package com.frostactive.aura.domain.schedule

import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.format.DateTimeParseException

class SyncValidationException(message: String) : Exception(message)

/** Port of `withCurrentSyncStartDates` (utils/deviceSyncDates.ts). */
object SyncDates {
    private val ISO = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    fun parseIso(value: String?): LocalDate? {
        if (value == null || !ISO.matches(value)) return null
        return try { LocalDate.parse(value) } catch (_: DateTimeParseException) { null }
    }

    /**
     * Pushes every enabled habit's `start_date` forward to [today] (never backwards) and validates `end_date`.
     * Challenge-managed device events keep their own challenge window.
     * @throws SyncValidationException with the same wording as the web app.
     */
    fun withCurrentSyncStartDates(config: JsonObject, today: LocalDate): JsonObject {
        val challengeEventIds = buildSet {
            config["ui_meta"].obj?.get("custom").list.forEach { e ->
                val o = e.obj ?: return@forEach
                if (o["challengeRole"].text() == "device") o["id"].text().takeIf { it.isNotEmpty() }?.let(::add)
            }
        }

        fun visit(value: JsonElement, path: String, validate: Boolean): JsonElement = when (value) {
            is JsonArray -> JsonArray(value.mapIndexed { i, v -> visit(v, "$path[$i]", validate) })
            is JsonObject -> {
                val id = value["id"].text()
                val challengeManaged = value.containsKey("start_date") && id.isNotEmpty() && id in challengeEventIds
                val shouldValidate = validate && value["enabled"].flag(true) && !challengeManaged
                val mapped = LinkedHashMap<String, JsonElement>()
                value.forEach { (k, v) -> mapped[k] = visit(v, "$path.$k", shouldValidate) }
                if (shouldValidate && value.containsKey("start_date")) {
                    val label = value["label"].text().ifEmpty { path }
                    val start = parseIso(value["start_date"].text(""))
                    val scheduledStart = if (start != null && start.isAfter(today)) start else today
                    val end = parseIso(value["end_date"].text(""))
                        ?: throw SyncValidationException("Cannot sync $label: its end date is invalid. Set a valid end date and try again.")
                    if (end.isBefore(scheduledStart)) throw SyncValidationException(
                        "Cannot sync $label: its end date ($end) is before the start date ($scheduledStart). Update the end date and try again."
                    )
                    mapped["start_date"] = JsonPrimitive(scheduledStart.toString())
                }
                JsonObject(mapped)
            }
            else -> value
        }
        return visit(config, "configuration", true) as JsonObject
    }
}

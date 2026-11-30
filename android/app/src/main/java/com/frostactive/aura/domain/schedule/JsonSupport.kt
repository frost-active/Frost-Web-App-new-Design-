package com.frostactive.aura.domain.schedule

import kotlinx.serialization.json.*

/** Small lenient accessors mirroring the defensive helpers in `syncedConfig.ts`. */
internal val JsonElement?.obj: JsonObject? get() = this as? JsonObject
internal val JsonElement?.list: List<JsonElement> get() = (this as? JsonArray)?.toList() ?: emptyList()
internal fun JsonElement?.text(fallback: String = ""): String = (this as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fallback
internal fun JsonElement?.flag(fallback: Boolean): Boolean = (this as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: fallback
internal fun JsonElement?.numOrNull(): Double? {
    val p = this as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    val v = if (p.isString) p.content.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull() else p.doubleOrNull
    return v?.takeIf { it.isFinite() }
}
internal fun JsonElement?.num(fallback: Double): Double = numOrNull() ?: fallback
internal fun JsonElement?.positive(fallback: Double): Double = numOrNull()?.takeIf { it > 0 } ?: fallback

/** JSON with recursively sorted keys so two copies of one configuration compare equal (`stableStringify`). */
fun stableStringify(value: JsonElement): String = sortKeys(value).toString()

private fun sortKeys(e: JsonElement): JsonElement = when (e) {
    is JsonObject -> JsonObject(e.entries.sortedBy { it.key }.associate { it.key to sortKeys(it.value) })
    is JsonArray -> JsonArray(e.map { sortKeys(it) })
    else -> e
}

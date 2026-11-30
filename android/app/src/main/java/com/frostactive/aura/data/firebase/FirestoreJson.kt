package com.frostactive.aura.data.firebase

import kotlinx.serialization.json.*

/** Converts between Firestore's `Map/List/Number` values and kotlinx JSON, keeping integers as integers. */
object FirestoreJson {
    fun toJson(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is JsonElement -> value
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Int -> JsonPrimitive(value)
        is Long -> JsonPrimitive(value)
        is Short -> JsonPrimitive(value.toInt())
        is Float -> numberToJson(value.toDouble())
        is Double -> numberToJson(value)
        is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to toJson(v) })
        is Iterable<*> -> JsonArray(value.map { toJson(it) })
        else -> JsonPrimitive(value.toString())
    }

    private fun numberToJson(d: Double): JsonPrimitive =
        if (d.isFinite() && d == Math.floor(d) && Math.abs(d) < 9.0e15) JsonPrimitive(d.toLong()) else JsonPrimitive(d)

    fun toFirestore(e: JsonElement): Any? = when (e) {
        is JsonNull -> null
        is JsonObject -> LinkedHashMap<String, Any?>().also { m -> e.forEach { (k, v) -> m[k] = toFirestore(v) } }
        is JsonArray -> e.map { toFirestore(it) }
        is JsonPrimitive -> when {
            e.isString -> e.content
            e.booleanOrNull != null -> e.boolean
            e.longOrNull != null -> e.long
            else -> e.double
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun toFirestoreMap(o: JsonObject): Map<String, Any?> = toFirestore(o) as Map<String, Any?>
}

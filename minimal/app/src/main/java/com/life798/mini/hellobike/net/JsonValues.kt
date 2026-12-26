package com.life798.mini.hellobike.net

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

/** Unknown service fields are harmless; malformed JSON and missing required values are not. */
internal val AppJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

internal fun parseObject(source: String): JsonObject = AppJson.parseToJsonElement(source) as? JsonObject
    ?: throw SerializationException("Expected a JSON object")

internal fun parseArray(source: String): JsonArray = AppJson.parseToJsonElement(source) as? JsonArray
    ?: throw SerializationException("Expected a JSON array")

/** Request fields contain only primitives or library JSON values, never arbitrary domain objects. */
internal fun jsonObjectOf(vararg fields: Pair<String, Any?>): JsonObject = buildJsonObject {
    fields.forEach { (key, value) -> if (value != null) put(key, jsonValue(value)) }
}

internal fun jsonArrayOf(values: Iterable<Any?> = emptyList()): JsonArray = JsonArray(values.map(::jsonValue))

private fun jsonValue(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is JsonElement -> value
    is String -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    is Number -> {
        require(value !is Double || value.isFinite())
        require(value !is Float || value.isFinite())
        JsonPrimitive(value)
    }
    else -> throw SerializationException("Unsupported JSON field type")
}

internal fun JsonObject.withField(key: String, value: Any?): JsonObject = JsonObject(toMutableMap().apply {
    if (value == null) remove(key) else put(key, jsonValue(value))
})

internal fun JsonObject.objectOrNull(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonArray.objectOrNull(index: Int): JsonObject? = getOrNull(index) as? JsonObject
internal fun JsonObject.arrayOrNull(key: String): JsonArray? = this[key] as? JsonArray

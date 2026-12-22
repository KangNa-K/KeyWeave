package com.knj.keyweave.migration

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

internal class LegacyRecordException(message: String) : IllegalArgumentException(message)

internal fun unsupported(reason: String): Nothing = throw LegacyRecordException(reason)

internal fun JsonElement.record(label: String): JsonObject =
    if (isJsonObject) asJsonObject else unsupported("$label 应为 JSON 对象")

internal fun JsonObject.value(name: String): JsonElement? = get(name)?.takeUnless { it.isJsonNull }

internal fun JsonObject.child(name: String): JsonObject? = value(name)?.record(name)

internal fun JsonObject.records(name: String): JsonArray? = value(name)?.let {
    if (it.isJsonArray) it.asJsonArray else unsupported("$name 应为 JSON 数组")
}

internal fun JsonObject.text(name: String): String? = value(name)?.let {
    if (it.isJsonPrimitive && it.asJsonPrimitive.isString) it.asString else unsupported("$name 应为字符串")
}

internal fun JsonObject.id(name: String): String =
    text(name)?.takeIf { it.isNotBlank() } ?: unsupported("缺少 $name")

internal fun JsonObject.flag(name: String, default: Boolean = false): Boolean = value(name)?.let {
    if (it.isJsonPrimitive && it.asJsonPrimitive.isBoolean) it.asBoolean else unsupported("$name 应为布尔值")
} ?: default

internal fun JsonElement.integer(label: String): Long =
    takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toLongOrNull()
        ?: unsupported("$label 应为整数")

internal fun JsonObject.number(name: String): Long? = value(name)?.integer(name)

internal fun JsonObject.int(name: String): Int? = number(name)?.let {
    if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else unsupported("$name 超出整数范围")
}

internal fun JsonObject.findRecord(collection: String, id: String): JsonObject? = records(collection)
    ?.asSequence()
    ?.filter { it.isJsonObject }
    ?.map { it.asJsonObject }
    ?.firstOrNull { it.get("id")?.let { value -> value.isJsonPrimitive && value.asString == id } == true }

internal fun JsonObject.requireEnabled(label: String) {
    if (!flag("enabled", true)) unsupported("$label 在 CSPDeck 中已停用")
}

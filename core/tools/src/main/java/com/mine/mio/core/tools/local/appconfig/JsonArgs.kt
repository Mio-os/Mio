package com.mine.mio.core.tools.local.appconfig

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

// 工具入参取值宽容层（单一权威）：类型不符 = 当作未提供（不抛、不猜、不把数字悄悄转成 id）。
// 数组语义：缺键 = 未提供；空数组 = 显式清空（两者不能合并，否则「清空」永远做不到）。
internal fun JsonElement.asStringOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

internal fun JsonElement.asStringListOrNull(): List<String>? =
    (this as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull }

internal fun JsonObject.rawStrOrNull(key: String): String? =
    this[key]?.asStringOrNull()

internal fun JsonObject.strOrNull(key: String): String? =
    this[key]?.asStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }

internal fun JsonObject.listOrNull(key: String): List<String>? = this[key]?.asStringListOrNull()

internal fun JsonObject.intOrNull(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.longOrNull(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

internal fun JsonObject.doubleOrNull(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

internal fun JsonObject.floatOrNull(key: String): Float? = doubleOrNull(key)?.toFloat()

internal fun JsonObject.boolOrNull(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.objOrNull(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.arrayOrNull(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonObject.isExplicitNull(key: String): Boolean = key in this && this[key] is JsonNull

/** 解析写操作载体：优先读 arguments["fields"] 对象，兼容顶层透传的常规字段。 */
internal fun JsonObject.fieldsPayload(metaKeys: Set<String>): JsonObject {
    val explicit = this["fields"] as? JsonObject
    if (explicit != null) return explicit
    val fallback = filterKeys { it !in metaKeys }
    return JsonObject(fallback)
}

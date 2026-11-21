package com.mine.minechat.core.tools.local.appconfig

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

// 工具入参取值宽容层（单一权威）：类型不符 = 当作未提供（不抛、不猜、不把数字悄悄转成 id）。
// 数组语义：缺键 = 未提供；空数组 = 显式清空（两者不能合并，否则「清空」永远做不到）。
internal fun JsonElement.asStringOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

internal fun JsonElement.asStringListOrNull(): List<String>? =
    (this as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull }

internal fun JsonObject.strOrNull(key: String): String? =
    this[key]?.asStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }

internal fun JsonObject.listOrNull(key: String): List<String>? = this[key]?.asStringListOrNull()

internal fun JsonObject.intOrNull(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.doubleOrNull(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

internal fun JsonObject.boolOrNull(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
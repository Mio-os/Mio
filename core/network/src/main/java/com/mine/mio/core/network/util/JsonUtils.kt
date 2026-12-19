package com.mine.mio.core.network.util

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// ── null-safe JSON 取值（网关常回 "usage": null，类型不符时返回 null 不抛异常） ──

internal val JsonElement.jsonObjectOrNull: JsonObject?
    get() = this as? JsonObject

internal val JsonElement.jsonArrayOrNull: JsonArray?
    get() = this as? JsonArray

internal val JsonElement.jsonPrimitiveOrNull: JsonPrimitive?
    get() = this as? JsonPrimitive

// ── 附加请求体片段深度合并（多协议共用）：对象递归合并，标量/数组覆盖，JsonNull = 摘除该键 ──

internal fun JsonObject.deepMerge(overlay: JsonObject?): JsonObject {
    if (overlay.isNullOrEmpty()) return this
    val merged = this.toMutableMap()
    overlay.forEach { (key, value) ->
        when {
            value is JsonNull -> merged.remove(key)
            value is JsonObject && merged[key] is JsonObject ->
                merged[key] = (merged[key] as JsonObject).deepMerge(value)
            value is JsonObject -> {
                val cleaned = emptyJsonObject().deepMerge(value)
                if (cleaned.isEmpty()) merged.remove(key) else merged[key] = cleaned
            }
            else -> merged[key] = value
        }
    }
    return JsonObject(merged)
}

private fun emptyJsonObject(): JsonObject = JsonObject(emptyMap())

// 保留键封口：合并前剥掉请求骨架键，模板只能补充参数、不能改写骨架（tools 是可选段，不剥）
internal fun JsonObject.withoutReservedKeys(): JsonObject =
    if (keys.none { it in RESERVED_REQUEST_KEYS }) this
    else JsonObject(filterKeys { it !in RESERVED_REQUEST_KEYS })

private val RESERVED_REQUEST_KEYS = setOf(
    "model", "messages", "stream", "stream_options",
    "input", "contents", "systemInstruction", "system",
    "system_instruction", "system_input",
)

package com.mine.minechat.core.network.util

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

// 附加请求体片段深度合并（三协议共用）：对象键递归合并，标量/数组整体覆盖，JsonNull = 摘除该键（递归清理）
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

// 空对象基底（递归清理的起点）
private fun emptyJsonObject(): JsonObject = JsonObject(emptyMap())

// 保留键封口：合并前剥掉请求骨架键，模板只能补充参数、不能改写骨架（tools 是可选段，不剥）
internal fun JsonObject.withoutReservedKeys(): JsonObject =
    if (keys.none { it in RESERVED_REQUEST_KEYS }) this
    else JsonObject(filterKeys { it !in RESERVED_REQUEST_KEYS })

// 请求骨架键（extraBody 不得覆盖）
private val RESERVED_REQUEST_KEYS = setOf("model", "messages", "stream", "stream_options")
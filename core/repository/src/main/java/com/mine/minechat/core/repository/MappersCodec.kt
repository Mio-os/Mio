package com.mine.minechat.core.repository

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

// 库列 JSON 编解码 codec：供 Mappers.kt 与 TavernMappers.kt 的列表/配置类列存取使用

// 字符串列表 → JSON 数组字符串（含特殊字符安全，区别于逗号拼接）
internal fun List<String>.toJsonArrayString(): String =
    JsonArray(map { JsonPrimitive(it) }).toString()

// mcp_server.args 列 → 参数列表：JSON 数组；旧逗号行/解析失败回退逗号切分，空串 → 空表
internal fun String.parseArgsColumn(): List<String> {
    if (isBlank()) return emptyList()
    runCatching {
        val element = Json.parseToJsonElement(this)
        if (element is JsonArray) {
            return element.mapNotNull { (it as? JsonPrimitive)?.content }
        }
    }
    return split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

// JSON 数组字符串 → 字符串列表（解析失败回退空表）
internal fun String.fromJsonArrayString(): List<String> =
    runCatching {
        val array = Json.parseToJsonElement(this) as? JsonArray
            ?: return emptyList()
        array.mapNotNull { el ->
            val p = el as? JsonPrimitive ?: return@mapNotNull null
            if (p.isString) p.content else null
        }
    }.getOrDefault(emptyList())

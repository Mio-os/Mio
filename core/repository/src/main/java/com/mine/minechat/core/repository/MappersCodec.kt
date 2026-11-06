package com.mine.minechat.core.repository

import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.log.MineLog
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

// 某协议的思考配置 → 存列 JSON；等于该协议默认（defaultThinking）时存空串
internal fun Map<ProviderType, ThinkingConfig>.columnStringFor(type: ProviderType): String {
    val cfg = this[type] ?: return ""
    return if (cfg == type.defaultThinking()) "" else Json.encodeToString(ThinkingConfig.serializer(), cfg)
}

// 存列 JSON → 该协议的思考配置；空串/解析失败不落键（读取侧回退协议默认）
internal fun MutableMap<ProviderType, ThinkingConfig>.putColumn(type: ProviderType, raw: String) {
    if (raw.isBlank()) return
    runCatching { Json.decodeFromString(ThinkingConfig.serializer(), raw) }.getOrNull()?.let { put(type, it) }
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

// 会话配置快照 → 存列 JSON（整包编码，不做稀疏省略）
internal fun SessionConfig.toColumnString(): String =
    Json.encodeToString(SessionConfig.serializer(), this)

// 存列 JSON → 会话配置快照；坏 JSON 记 W 后返回 null（未落库态哨兵）。
// ignoreUnknownKeys：payload 键随版本演化，退役键留在存量行里不得整包判坏
private val configJson = Json { ignoreUnknownKeys = true }

internal fun String?.configFromColumn(sessionId: String): SessionConfig? {
    if (isNullOrBlank()) return null
    return runCatching { configJson.decodeFromString(SessionConfig.serializer(), this) }
        .getOrElse {
            MineLog.w("SessionConfig", "会话 $sessionId 的 config 坏 JSON，按未落库态处理（哨兵回退一次）")
            null
        }
}

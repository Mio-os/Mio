package com.mine.mio.feature.tools

import com.mine.mio.core.model.McpTransport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

// MCP 请求头单行键值对（稳定 id 用于 Compose 行键，增删不丢焦点）。
data class McpHeaderEntry(
    val id: Long,
    val key: String = "",
    val value: String = "",
)

// MCP 服务器详情页状态：配置字段（name/transport/url/headers/enabled）+ 长时开关 + OAuth 态。
data class McpServerDetailUiState(
    val serverId: String = "",
    val name: String = "",
    val transport: McpTransport = McpTransport.HTTP,
    val url: String = "",
    val headersJson: String = "",
    val headers: List<McpHeaderEntry> = emptyList(),
    val enabled: Boolean = true,
    // 「长时任务运行」：放宽 tools/call 与 tasks 轮询上限（120s → 300s），拨动即生效。
    val longTask: Boolean = false,
    val oauthAuthorized: Boolean = false,
    val oauthBusy: Boolean = false,
    val oauthError: String? = null,
)

// 请求头 JSON 与键值对列表双向编解码（与持久化 headersJson 完全兼容）。
internal object McpHeaderCodec {

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(raw: String, nextId: () -> Long): List<McpHeaderEntry> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        val obj = runCatching { json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull() ?: return emptyList()
        return obj.entries.map { (k, v) ->
            val valueText = (v as? JsonPrimitive)?.contentOrNull ?: v.toString()
            McpHeaderEntry(id = nextId(), key = k, value = valueText)
        }
    }

    fun encode(entries: List<McpHeaderEntry>): String {
        val valid = entries.mapNotNull { entry ->
            val k = entry.key.trim()
            if (k.isEmpty()) null else k to entry.value.trim()
        }
        if (valid.isEmpty()) return ""
        val obj = buildJsonObject {
            valid.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
        }
        return json.encodeToString(JsonObject.serializer(), obj)
    }
}

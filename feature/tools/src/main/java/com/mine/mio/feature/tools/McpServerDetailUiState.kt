package com.mine.mio.feature.tools

import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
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

// MCP 服务器详情页状态：配置字段（name/transport/url/headers/enabled）+ 校验/保存态 + 长时开关 + OAuth 态。
data class McpServerDetailUiState(
    val serverId: String = "",
    val name: String = "",
    val nameError: String? = null,
    val transport: McpTransport = McpTransport.HTTP,
    val url: String = "",
    val urlError: String? = null,
    val command: String = "",
    val args: List<String> = emptyList(),
    val headersJson: String = "",
    val headers: List<McpHeaderEntry> = emptyList(),
    val enabled: Boolean = true,
    // 「长时任务运行」：放宽 tools/call 与 tasks 轮询上限（120s → 300s），拨动即生效。
    val longTask: Boolean = false,
    val saving: Boolean = false,
    val oauthAuthorized: Boolean = false,
    val oauthBusy: Boolean = false,
    val oauthError: String? = null,
)

// MCP 表单校验共用标签与错误文案规范化（与 Rust / Desktop `MCP 服务 URL` 1:1 对齐）。
internal const val MCP_URL_LABEL = "MCP 服务 URL"

internal fun formatMcpError(error: Throwable, fallback: String): String {
    val detail = error.message?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
    return detail.ifEmpty { fallback }
}

internal fun String.mcpSingleLine(): String = filterNot { it == '\n' || it == '\r' }

// 协程异步调用受控守卫：绝不吞 CancellationException，所有异常统一落 MineLog.w 后交由 onError 兜底。
internal inline fun <T> guardedMcpCall(
    tag: String,
    op: String,
    onError: (Exception) -> T,
    block: () -> T,
): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    MineLog.w(tag, "$op failed", e)
    onError(e)
}

internal fun McpServer.toDetailUiState(
    longTask: Boolean,
    oauthAuthorized: Boolean,
    allocateHeaderId: () -> Long,
): McpServerDetailUiState = McpServerDetailUiState(
    serverId = id,
    name = name,
    transport = transport,
    url = url,
    command = command,
    args = args,
    headersJson = headersJson,
    headers = McpHeaderCodec.parse(headersJson, allocateHeaderId),
    enabled = enabled,
    longTask = longTask,
    oauthAuthorized = oauthAuthorized,
)

internal fun McpServerDetailUiState.applySaveFailure(targetServerId: String, message: String): McpServerDetailUiState =
    if (serverId != targetServerId) this else copy(
        urlError = if (message.contains("URL", ignoreCase = true)) message else urlError,
        nameError = if (message.contains("名称")) message else nameError,
    )

internal fun McpServerDetailUiState.applySaveSuccess(
    targetServerId: String,
    submittedName: String,
    submittedUrl: String,
    trimmedName: String,
    trimmedUrl: String,
): McpServerDetailUiState = if (serverId != targetServerId) this else copy(
    name = if (name == submittedName) trimmedName else name,
    url = if (url == submittedUrl) trimmedUrl else url,
    nameError = null,
    urlError = null,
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

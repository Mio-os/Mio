package com.mine.mio.core.runtime

import com.mine.mio.core.domain.tool.PluginMessagePartDto
import com.mine.mio.core.model.ChatMessagePart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement

// 将领域 ChatMessagePart 映射为插件可见的脱敏分片 DTO（NativeState 属跨轮协议内部态，向插件隐身返回 null）。
internal object PluginMessagePartMapper {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun toDto(part: ChatMessagePart): PluginMessagePartDto? = when (part) {
        is ChatMessagePart.Text -> PluginMessagePartDto(
            type = "text",
            content = part.content,
        )
        is ChatMessagePart.Thinking -> PluginMessagePartDto(
            type = "thinking",
            content = part.content,
            createdAt = part.createdAt,
            finishedAt = part.finishedAt,
        )
        is ChatMessagePart.Tool -> PluginMessagePartDto(
            type = "tool",
            name = part.name,
            content = part.content,
            arguments = part.arguments,
            toolCallId = part.toolCallId,
            running = part.running,
        )
        is ChatMessagePart.Image -> PluginMessagePartDto(
            type = "image",
            url = part.url,
        )
        is ChatMessagePart.Document -> PluginMessagePartDto(
            type = "document",
            url = part.url,
            fileName = part.fileName,
        )
        is ChatMessagePart.Summary -> PluginMessagePartDto(
            type = "summary",
            content = part.content,
            foldedFromId = part.foldedFromId,
            foldedToId = part.foldedToId,
            createdAt = part.createdAt,
        )
        is ChatMessagePart.Deliverable -> PluginMessagePartDto(
            type = "deliverable",
            path = part.path,
            description = part.description,
        )
        is ChatMessagePart.WebSearch -> PluginMessagePartDto(
            type = "web_search",
            meta = runCatching { json.encodeToJsonElement(part.report) as? JsonObject }.getOrNull(),
        )
        is ChatMessagePart.A2ui -> PluginMessagePartDto(
            type = "a2ui",
            content = part.raw,
            closed = part.closed,
        )
        is ChatMessagePart.McpApp -> PluginMessagePartDto(
            type = "mcp_app",
            serverId = part.serverId,
            name = part.toolName,
            resourceUri = part.resourceUri,
            title = part.title,
            arguments = part.arguments,
            resultJson = part.resultJson,
        )
        is ChatMessagePart.Hook -> PluginMessagePartDto(
            type = "hook",
            name = part.title,
            content = part.detail,
            running = part.running,
            meta = runCatching { json.encodeToJsonElement(part) as? JsonObject }.getOrNull(),
        )
        is ChatMessagePart.NativeState -> null
    }
}

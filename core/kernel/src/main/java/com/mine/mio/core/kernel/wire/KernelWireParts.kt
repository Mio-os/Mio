package com.mine.mio.core.kernel.wire

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PartDelta
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

// part 编解码（KernelWire 拆件，守 300 硬门）：ChatMessagePart 八型 ⇄ JsonObject；
// 未知 part type 解码侧跳过（坏行跳过纪律，绝不炸）。小工具复用 KernelWire 的 internal 件。

fun KernelWire.encodeParts(parts: List<ChatMessagePart>): JsonArray =
    buildJsonArray { parts.forEach { add(encodePart(it)) } }

fun KernelWire.decodeParts(element: kotlinx.serialization.json.JsonElement?): List<ChatMessagePart> =
    element?.jsonArray?.mapNotNull { runCatching { decodePart(it.jsonObject) }.getOrNull() }.orEmpty()

fun KernelWire.encodePartDeltas(deltas: List<PartDelta>): JsonArray =
    buildJsonArray { deltas.forEach { add(encodePartDelta(it)) } }

fun KernelWire.decodePartDeltas(element: kotlinx.serialization.json.JsonElement?): List<PartDelta> =
    element?.jsonArray?.mapNotNull { runCatching { decodePartDelta(it.jsonObject) }.getOrNull() }.orEmpty()

private fun KernelWire.encodePartDelta(delta: PartDelta): JsonObject = when (delta) {
    is PartDelta.Reset -> obj {
        put("op", "reset")
        put("parts", encodeParts(delta.parts))
    }
    is PartDelta.AppendPart -> obj {
        put("op", "append_part")
        put("part", encodePart(delta.part))
    }
    is PartDelta.ReplacePart -> obj {
        put("op", "replace_part")
        put("index", delta.index)
        put("part", encodePart(delta.part))
    }
    is PartDelta.AppendText -> obj {
        put("op", "append_text")
        put("index", delta.index)
        put("delta", delta.delta)
    }
    is PartDelta.AppendThinking -> obj {
        put("op", "append_thinking")
        put("index", delta.index)
        put("delta", delta.delta)
        delta.finishedAt?.let { put("finishedAt", it) }
    }
}

private fun KernelWire.decodePartDelta(json: JsonObject): PartDelta? = when (str(json, "op")) {
    "reset" -> PartDelta.Reset(decodeParts(json["parts"]))
    "append_part" -> json["part"]?.jsonObject?.let { decodePart(it) }?.let { PartDelta.AppendPart(it) }
    "replace_part" -> json["part"]?.jsonObject?.let { decodePart(it) }?.let {
        PartDelta.ReplacePart(int(json, "index"), it)
    }
    "append_text" -> PartDelta.AppendText(int(json, "index"), str(json, "delta"))
    "append_thinking" -> PartDelta.AppendThinking(
        index = int(json, "index"),
        delta = str(json, "delta"),
        finishedAt = optLong(json, "finishedAt"),
    )
    else -> null
}

private fun KernelWire.encodePart(part: ChatMessagePart): JsonObject = when (part) {
    is ChatMessagePart.Thinking -> obj {
        put("type", "thinking")
        put("content", part.content)
        put("createdAt", part.createdAt)
        part.finishedAt?.let { put("finishedAt", it) }
        part.signature?.let { put("signature", it) }
    }
    is ChatMessagePart.Text -> obj { put("type", "text"); put("content", part.content) }
    is ChatMessagePart.Tool -> obj {
        put("type", "tool")
        put("name", part.name)
        put("content", part.content)
        put("arguments", part.arguments)
        put("running", part.running)
        part.toolCallId?.let { put("toolCallId", it) }
        part.thoughtSignature?.let { put("thoughtSignature", it) }
    }
    is ChatMessagePart.Image -> obj { put("type", "image"); put("url", part.url) }
    is ChatMessagePart.Document -> obj {
        put("type", "document")
        put("url", part.url)
        put("fileName", part.fileName)
    }
    is ChatMessagePart.Summary -> obj {
        put("type", "summary")
        put("content", part.content)
        put("foldedFromId", part.foldedFromId)
        put("foldedToId", part.foldedToId)
        put("createdAt", part.createdAt)
    }
    is ChatMessagePart.Deliverable -> obj {
        put("type", "deliverable")
        put("path", part.path)
        put("description", part.description)
    }
    is ChatMessagePart.WebSearch -> obj {
        put("type", "web_search")
        put("report", Json.encodeToString(part.report.forStorage()))
    }
    is ChatMessagePart.A2ui -> obj {
        put("type", "a2ui")
        put("raw", part.raw)
    }
    is ChatMessagePart.McpApp -> obj {
        put("type", "mcp_app")
        put("serverId", part.serverId)
        put("toolName", part.toolName)
        put("resourceUri", part.resourceUri)
        put("title", part.title)
        put("arguments", part.arguments)
        put("resultJson", part.resultJson)
    }
    is ChatMessagePart.Hook -> obj {
        put("type", "hook")
        put("hookId", part.hookId)
        put("stage", part.stage)
        put("title", part.title)
        put("detail", part.detail)
        put("status", part.status)
        part.durationMs?.let { put("durationMs", it) }
        put("running", part.running)
    }
    is ChatMessagePart.NativeState -> obj {
        put("type", "native_state")
        put("protocol", part.protocol)
        put("originProviderId", part.originProviderId)
        put("originModelId", part.originModelId)
        put("payload", part.payload)
        part.blockOrder?.let { order ->
            put("blockOrder", buildJsonArray { order.forEach { add(JsonPrimitive(it)) } })
        }
    }
}

private fun KernelWire.decodePart(json: JsonObject): ChatMessagePart? = when (str(json, "type")) {
    "thinking" -> ChatMessagePart.Thinking(
        content = str(json, "content"),
        createdAt = long(json, "createdAt"),
        finishedAt = optLong(json, "finishedAt"),
        signature = opt(json, "signature"),
    )
    "text" -> ChatMessagePart.Text(str(json, "content"))
    "tool" -> ChatMessagePart.Tool(
        name = str(json, "name"),
        content = str(json, "content"),
        arguments = str(json, "arguments"),
        running = bool(json, "running") ?: false,
        toolCallId = opt(json, "toolCallId"),
        thoughtSignature = optWireString(json, "thoughtSignature"),
    )
    "image" -> ChatMessagePart.Image(str(json, "url"))
    "document" -> ChatMessagePart.Document(str(json, "url"), str(json, "fileName"))
    "summary" -> ChatMessagePart.Summary(
        content = str(json, "content"),
        foldedFromId = str(json, "foldedFromId"),
        foldedToId = str(json, "foldedToId"),
        createdAt = long(json, "createdAt"),
    )
    "deliverable" -> ChatMessagePart.Deliverable(str(json, "path"), str(json, "description"))
    "web_search" -> ChatMessagePart.WebSearch(Json.decodeFromString(str(json, "report")))
    "a2ui" -> ChatMessagePart.A2ui(str(json, "raw"))
    "mcp_app" -> ChatMessagePart.McpApp(
        serverId = str(json, "serverId"),
        toolName = str(json, "toolName"),
        resourceUri = str(json, "resourceUri"),
        title = str(json, "title"),
        arguments = str(json, "arguments"),
        resultJson = str(json, "resultJson"),
    )
    "hook" -> ChatMessagePart.Hook(
        hookId = str(json, "hookId"),
        stage = str(json, "stage"),
        title = str(json, "title"),
        detail = str(json, "detail"),
        status = str(json, "status").ifBlank { "completed" },
        durationMs = optLong(json, "durationMs"),
        running = bool(json, "running") ?: false,
    )
    "native_state" -> decodeNativeState(json)
    else -> null
}

private fun optWireString(json: JsonObject, key: String): String? =
    (json[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun decodeNativeState(json: JsonObject): ChatMessagePart.NativeState? {
    val protocol = optWireString(json, "protocol") ?: return null
    val payload = json["payload"] ?: return null
    val blockOrder = (json["blockOrder"] as? JsonArray)?.mapNotNull { elem ->
        (elem as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
    return ChatMessagePart.NativeState(
        protocol = protocol,
        originProviderId = optWireString(json, "originProviderId").orEmpty(),
        originModelId = optWireString(json, "originModelId").orEmpty(),
        payload = payload,
        blockOrder = blockOrder,
    )
}

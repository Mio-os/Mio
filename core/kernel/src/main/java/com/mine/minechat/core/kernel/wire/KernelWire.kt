package com.mine.minechat.core.kernel.wire

import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.kernel.KernelEvent
import com.mine.minechat.core.kernel.KernelEventEnvelope
import com.mine.minechat.core.kernel.KernelEventTypes
import com.mine.minechat.core.kernel.RunId
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RunSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

// wire 信封（#81 T10.2）：type = KernelEventTypes 常量（单一权威）；payload = 各型字段；
// 未知 type 解码侧容忍（null），跨版本可读——对齐 session-log 信封纪律。
data class WireEnvelope(
    val seq: Long,
    val ts: Long,
    val sessionId: String,
    val runId: String?,
    val type: String,
    val payload: JsonObject,
)

// 内核 wire 编解码器（#81 T10.2，core:kernel/wire/）：
// - 事件：KernelEventEnvelope ⇄ WireEnvelope（14 型全编解码；未知 type → null 容忍）。
// - 请求：TurnRequest.Send/Regenerate ⇄ JsonObject（**Subagent 不跨 wire**——携带进程内回调，只走进程内提交）；
//   Send 的预办字段（persistedUserId/promptHistory/assistantId）是进程内姿态（D4），不跨 wire——跨进程提交一律自持。
// - part：ChatMessagePart 七型编解码；未知 part type 解码侧跳过（坏行跳过纪律，绝不炸）。
// 纯手工 JsonObject（无 @Serializable 插件）——与 FileKernelStore 同款风格。
object KernelWire {

    // ---- 事件编解码 ----

    fun encode(envelope: KernelEventEnvelope): WireEnvelope {
        val e = envelope.event
        val payload = when (e) {
            is KernelEvent.TurnStarted -> obj { put("runId", e.runId.value) }
            is KernelEvent.StepStarted -> obj { put("step", e.step) }
            is KernelEvent.TextDelta -> obj { put("text", e.text) }
            is KernelEvent.ThinkingDelta -> obj { put("text", e.text) }
            is KernelEvent.ToolCallStarted -> obj {
                put("name", e.name)
                put("arguments", e.arguments)
            }
            is KernelEvent.ToolCallResult -> obj {
                put("name", e.name)
                put("isError", e.isError)
                put("result", e.result)
            }
            is KernelEvent.TurnFailed -> obj { put("message", e.message) }
            is KernelEvent.PartsSnapshot -> obj { put("parts", encodeParts(e.parts)) }
            is KernelEvent.LiveStats -> obj {
                put("usage", KernelWireStatsCodec.encodeUsage(e.usage))
                put("stats", KernelWireStatsCodec.encodeStats(e.stats))
            }
            is KernelEvent.StepEnded -> obj { put("step", e.step) }
            is KernelEvent.NodeStarted -> obj { put("name", e.name) }
            is KernelEvent.NodeEnded -> obj { put("name", e.name) }
            is KernelEvent.ModelChanged -> obj {
                put("fromModelId", e.fromModelId)
                put("toModelId", e.toModelId)
            }
            is KernelEvent.TurnEnded -> obj {
                put("runId", e.runId.value)
                put("reason", e.reason)
                e.messageId?.let { put("messageId", it) }
            }
        }
        return WireEnvelope(
            seq = envelope.seq,
            ts = envelope.ts,
            sessionId = e.sessionId,
            runId = when (e) {
                is KernelEvent.TurnStarted -> e.runId.value
                is KernelEvent.TurnEnded -> e.runId.value
                else -> null
            },
            type = when (e) {
                is KernelEvent.TurnStarted -> KernelEventTypes.TURN_STARTED
                is KernelEvent.StepStarted -> KernelEventTypes.STEP_STARTED
                is KernelEvent.TextDelta -> KernelEventTypes.TEXT_DELTA
                is KernelEvent.ThinkingDelta -> KernelEventTypes.THINKING_DELTA
                is KernelEvent.ToolCallStarted -> KernelEventTypes.TOOL_CALL_STARTED
                is KernelEvent.ToolCallResult -> KernelEventTypes.TOOL_CALL_RESULT
                is KernelEvent.TurnFailed -> KernelEventTypes.TURN_FAILED
                is KernelEvent.PartsSnapshot -> KernelEventTypes.PARTS_SNAPSHOT
                is KernelEvent.LiveStats -> KernelEventTypes.LIVE_STATS
                is KernelEvent.StepEnded -> KernelEventTypes.STEP_ENDED
                is KernelEvent.NodeStarted -> KernelEventTypes.NODE_STARTED
                is KernelEvent.NodeEnded -> KernelEventTypes.NODE_ENDED
                is KernelEvent.ModelChanged -> KernelEventTypes.MODEL_CHANGED
                is KernelEvent.TurnEnded -> KernelEventTypes.TURN_ENDED
            },
            payload = payload,
        )
    }

    // 未知 type / 坏载荷 → null（容忍，绝不炸）。
    fun decode(env: WireEnvelope): KernelEvent? {
        val p = env.payload
        return when (env.type) {
            KernelEventTypes.TURN_STARTED -> KernelEvent.TurnStarted(env.sessionId, RunId(str(p, "runId")))
            KernelEventTypes.STEP_STARTED -> KernelEvent.StepStarted(env.sessionId, int(p, "step"))
            KernelEventTypes.TEXT_DELTA -> KernelEvent.TextDelta(env.sessionId, str(p, "text"))
            KernelEventTypes.THINKING_DELTA -> KernelEvent.ThinkingDelta(env.sessionId, str(p, "text"))
            KernelEventTypes.TOOL_CALL_STARTED -> KernelEvent.ToolCallStarted(env.sessionId, str(p, "name"), str(p, "arguments"))
            KernelEventTypes.TOOL_CALL_RESULT -> KernelEvent.ToolCallResult(env.sessionId, str(p, "name"), bool(p, "isError") ?: false, str(p, "result"))
            KernelEventTypes.TURN_FAILED -> KernelEvent.TurnFailed(env.sessionId, str(p, "message"))
            KernelEventTypes.PARTS_SNAPSHOT -> KernelEvent.PartsSnapshot(env.sessionId, decodeParts(p["parts"]))
            KernelEventTypes.LIVE_STATS -> KernelEvent.LiveStats(
                env.sessionId,
                KernelWireStatsCodec.decodeUsage(p["usage"]) ?: com.mine.minechat.core.model.TokenUsage(),
                KernelWireStatsCodec.decodeStats(p["stats"]) ?: com.mine.minechat.core.model.GenerationStats(),
            )
            KernelEventTypes.STEP_ENDED -> KernelEvent.StepEnded(env.sessionId, int(p, "step"))
            KernelEventTypes.NODE_STARTED -> KernelEvent.NodeStarted(env.sessionId, str(p, "name"))
            KernelEventTypes.NODE_ENDED -> KernelEvent.NodeEnded(env.sessionId, str(p, "name"))
            KernelEventTypes.MODEL_CHANGED -> KernelEvent.ModelChanged(env.sessionId, str(p, "fromModelId"), str(p, "toModelId"))
            KernelEventTypes.TURN_ENDED -> KernelEvent.TurnEnded(env.sessionId, RunId(str(p, "runId")), str(p, "reason"), opt(p, "messageId"))
            else -> null
        }
    }

    // ---- 请求编解码（TurnRequest ⇄ JsonObject）----

    // Subagent → null（进程内回调不可序列化，只走进程内提交）；Send 预办字段不跨 wire（自持姿态）。
    fun encodeRequest(request: TurnRequest): JsonObject? = when (request) {
        is TurnRequest.Send -> obj {
            put("kind", "send")
            put("sessionId", request.sessionId)
            put("input", encodeParts(request.input))
            put("source", request.source.name)
            request.modelOverride?.let { put("modelOverride", it) }
            request.replyId?.let { put("replyId", it) }
        }
        is TurnRequest.Regenerate -> obj {
            put("kind", "regenerate")
            put("sessionId", request.sessionId)
            put("targetMessageId", request.targetMessageId)
            put("source", request.source.name)
            put("replyId", request.replyId)
            put("assistantId", request.assistantId)
            put("promptHistory", encodeHistory(request.promptHistory))
        }
        is TurnRequest.Subagent -> null
    }

    fun decodeRequest(json: JsonObject): TurnRequest? = runCatching {
        when (str(json, "kind")) {
            "send" -> TurnRequest.Send(
                sessionId = str(json, "sessionId"),
                input = decodeParts(json["input"]),
                source = RunSource.valueOf(str(json, "source")),
                modelOverride = opt(json, "modelOverride"),
                replyId = opt(json, "replyId"),
            )
            "regenerate" -> TurnRequest.Regenerate(
                sessionId = str(json, "sessionId"),
                targetMessageId = str(json, "targetMessageId"),
                source = RunSource.valueOf(str(json, "source")),
                replyId = str(json, "replyId"),
                assistantId = str(json, "assistantId"),
                promptHistory = decodeHistory(json["promptHistory"]),
            )
            else -> null
        }
    }.getOrNull()

    // ---- part 编解码（七型；未知 type 解码侧跳过）----

    fun encodeParts(parts: List<ChatMessagePart>): JsonArray = buildJsonArray { parts.forEach { add(encodePart(it)) } }

    fun decodeParts(element: kotlinx.serialization.json.JsonElement?): List<ChatMessagePart> =
        element?.jsonArray?.mapNotNull { runCatching { decodePart(it.jsonObject) }.getOrNull() }.orEmpty()

    private fun encodePart(part: ChatMessagePart): JsonObject = when (part) {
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
    }

    private fun decodePart(json: JsonObject): ChatMessagePart? = when (str(json, "type")) {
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
        else -> null
    }

    // ---- 历史编解码（消息最小形状：id/role/parts/parentId——组装面只消费这些）----

    private fun encodeHistory(history: List<ChatMessage>): JsonArray = buildJsonArray {
        history.forEach { m ->
            add(
                obj {
                    put("id", m.id)
                    put("role", m.role.name)
                    put("parts", encodeParts(m.parts))
                    m.parentId?.let { put("parentId", it) }
                },
            )
        }
    }

    private fun decodeHistory(element: kotlinx.serialization.json.JsonElement?): List<ChatMessage> =
        element?.jsonArray?.mapNotNull { row ->
            runCatching {
                val o = row.jsonObject
                ChatMessage(
                    id = str(o, "id"),
                    role = ChatRole.valueOf(str(o, "role")),
                    parts = decodeParts(o["parts"]),
                    parentId = opt(o, "parentId"),
                )
            }.getOrNull()
        }.orEmpty()

    // ---- 实时统计编解码（LiveStats 载荷）已拆至同包 KernelWireStatsCodec.kt（守 300 硬门）----

    // ---- 小工具 ----

    private fun obj(block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject(block)

    private fun str(o: JsonObject, key: String): String = o[key]!!.jsonPrimitive.content

    private fun opt(o: JsonObject, key: String): String? = o[key]?.jsonPrimitive?.content

    private fun int(o: JsonObject, key: String): Int = o[key]!!.jsonPrimitive.content.toInt()

    private fun long(o: JsonObject, key: String): Long = o[key]!!.jsonPrimitive.longOrNull ?: 0L

    private fun optLong(o: JsonObject, key: String): Long? = o[key]?.jsonPrimitive?.longOrNull

    private fun bool(o: JsonObject, key: String): Boolean? = o[key]?.jsonPrimitive?.booleanOrNull
}

package com.mine.mio.core.kernel.wire

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.kernel.KernelEvent
import com.mine.mio.core.kernel.KernelEventEnvelope
import com.mine.mio.core.kernel.KernelEventTypes
import com.mine.mio.core.kernel.RunId
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RunSource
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
// - part：ChatMessagePart 八型编解码（拆至同包 KernelWireParts.kt）；未知 part type 解码侧跳过（坏行跳过纪律，绝不炸）。
// 纯手工 JsonObject（无 @Serializable 插件）——与 FileKernelStore 同款风格。
object KernelWire {

    // ---- 事件编解码 ----

    fun encode(envelope: KernelEventEnvelope): WireEnvelope {
        val e = envelope.event
        val payload = when (e) {
            is KernelEvent.TurnStarted -> obj { put("runId", e.runId.value); e.replyId?.let { put("replyId", it) } }
            is KernelEvent.StepStarted -> obj { put("step", e.step) }
            is KernelEvent.TextDelta -> obj { put("text", e.text) }
            is KernelEvent.OutputReady -> KernelWireOutputCodec.encode(e)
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
            is KernelEvent.TurnFailed -> obj { put("message", e.message); e.runId?.let { put("runId", it.value) } }
            is KernelEvent.PartsSnapshot -> obj { put("parts", encodeParts(e.parts)); e.replyId?.let { put("replyId", it) } }
            is KernelEvent.PartDeltas -> obj {
                put("deltas", encodePartDeltas(e.deltas))
                e.replyId?.let { put("replyId", it) }
            }
            is KernelEvent.LiveStats -> obj {
                put("usage", KernelWireStatsCodec.encodeUsage(e.usage))
                put("stats", KernelWireStatsCodec.encodeStats(e.stats))
                e.replyId?.let { put("replyId", it) }
            }
            is KernelEvent.StepEnded -> obj { put("step", e.step) }
            is KernelEvent.NodeStarted -> obj { put("name", e.name) }
            is KernelEvent.NodeEnded -> obj { put("name", e.name) }
            is KernelEvent.ActivityStarted -> obj {
                put("hookId", e.hookId)
                put("stage", e.stage)
                put("label", e.label)
            }
            is KernelEvent.ActivityEnded -> obj {
                put("hookId", e.hookId)
                put("stage", e.stage)
            }
            is KernelEvent.HookExecuted -> obj {
                put("hookId", e.hookId)
                put("event", e.event)
                put("outcome", e.outcome)
                put("durationMs", e.durationMs)
                e.detail?.let { put("detail", it) }
                e.runId?.let { put("runId", it.value) }
            }
            is KernelEvent.ModelChanged -> obj {
                put("fromModelId", e.fromModelId)
                put("toModelId", e.toModelId)
            }
            is KernelEvent.TurnEnded -> obj {
                put("runId", e.runId.value)
                put("reason", e.reason)
                e.messageId?.let { put("messageId", it) }
                e.replyId?.let { put("replyId", it) }
                e.usage?.let { put("usage", KernelWireStatsCodec.encodeUsage(it)) }
            }
        }
        return WireEnvelope(
            seq = envelope.seq,
            ts = envelope.ts,
            sessionId = e.sessionId,
            runId = when (e) {
                is KernelEvent.TurnStarted -> e.runId.value
                is KernelEvent.OutputReady -> e.runId.value
                is KernelEvent.TurnEnded -> e.runId.value
                is KernelEvent.TurnFailed -> e.runId?.value
                is KernelEvent.HookExecuted -> e.runId?.value
                else -> null
            },
            type = when (e) {
                is KernelEvent.TurnStarted -> KernelEventTypes.TURN_STARTED
                is KernelEvent.StepStarted -> KernelEventTypes.STEP_STARTED
                is KernelEvent.TextDelta -> KernelEventTypes.TEXT_DELTA
                is KernelEvent.OutputReady -> KernelEventTypes.OUTPUT_READY
                is KernelEvent.ThinkingDelta -> KernelEventTypes.THINKING_DELTA
                is KernelEvent.ToolCallStarted -> KernelEventTypes.TOOL_CALL_STARTED
                is KernelEvent.ToolCallResult -> KernelEventTypes.TOOL_CALL_RESULT
                is KernelEvent.TurnFailed -> KernelEventTypes.TURN_FAILED
                is KernelEvent.PartsSnapshot -> KernelEventTypes.PARTS_SNAPSHOT
                is KernelEvent.PartDeltas -> KernelEventTypes.PART_DELTAS
                is KernelEvent.LiveStats -> KernelEventTypes.LIVE_STATS
                is KernelEvent.StepEnded -> KernelEventTypes.STEP_ENDED
                is KernelEvent.NodeStarted -> KernelEventTypes.NODE_STARTED
                is KernelEvent.NodeEnded -> KernelEventTypes.NODE_ENDED
                is KernelEvent.ActivityStarted -> KernelEventTypes.ACTIVITY_STARTED
                is KernelEvent.ActivityEnded -> KernelEventTypes.ACTIVITY_ENDED
                is KernelEvent.HookExecuted -> KernelEventTypes.HOOK_EXECUTED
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
            KernelEventTypes.TURN_STARTED -> KernelEvent.TurnStarted(env.sessionId, RunId(str(p, "runId")), opt(p, "replyId"))
            KernelEventTypes.STEP_STARTED -> KernelEvent.StepStarted(env.sessionId, int(p, "step"))
            KernelEventTypes.TEXT_DELTA -> KernelEvent.TextDelta(env.sessionId, str(p, "text"))
            KernelEventTypes.OUTPUT_READY -> KernelWireOutputCodec.decode(env)
            KernelEventTypes.THINKING_DELTA -> KernelEvent.ThinkingDelta(env.sessionId, str(p, "text"))
            KernelEventTypes.TOOL_CALL_STARTED -> KernelEvent.ToolCallStarted(env.sessionId, str(p, "name"), str(p, "arguments"))
            KernelEventTypes.TOOL_CALL_RESULT -> KernelEvent.ToolCallResult(env.sessionId, str(p, "name"), bool(p, "isError") ?: false, str(p, "result"))
            KernelEventTypes.TURN_FAILED -> KernelEvent.TurnFailed(
                env.sessionId, str(p, "message"), (opt(p, "runId") ?: env.runId)?.let(::RunId),
            )
            KernelEventTypes.PARTS_SNAPSHOT -> KernelEvent.PartsSnapshot(env.sessionId, decodeParts(p["parts"]), opt(p, "replyId"))
            KernelEventTypes.PART_DELTAS -> KernelEvent.PartDeltas(env.sessionId, decodePartDeltas(p["deltas"]), opt(p, "replyId"))
            KernelEventTypes.LIVE_STATS -> KernelEvent.LiveStats(
                env.sessionId,
                KernelWireStatsCodec.decodeUsage(p["usage"]) ?: com.mine.mio.core.model.TokenUsage(),
                KernelWireStatsCodec.decodeStats(p["stats"]) ?: com.mine.mio.core.model.GenerationStats(),
                opt(p, "replyId"),
            )
            KernelEventTypes.STEP_ENDED -> KernelEvent.StepEnded(env.sessionId, int(p, "step"))
            KernelEventTypes.NODE_STARTED -> KernelEvent.NodeStarted(env.sessionId, str(p, "name"))
            KernelEventTypes.NODE_ENDED -> KernelEvent.NodeEnded(env.sessionId, str(p, "name"))
            KernelEventTypes.ACTIVITY_STARTED -> KernelEvent.ActivityStarted(
                env.sessionId, str(p, "hookId"), str(p, "stage"), str(p, "label"),
            )
            KernelEventTypes.ACTIVITY_ENDED -> KernelEvent.ActivityEnded(
                env.sessionId, str(p, "hookId"), str(p, "stage"),
            )
            KernelEventTypes.HOOK_EXECUTED -> KernelEvent.HookExecuted(
                sessionId = env.sessionId,
                hookId = str(p, "hookId"),
                event = str(p, "event"),
                outcome = str(p, "outcome"),
                durationMs = p["durationMs"]?.jsonPrimitive?.longOrNull ?: 0L,
                detail = opt(p, "detail"),
                runId = (opt(p, "runId") ?: env.runId)?.let(::RunId),
            )
            KernelEventTypes.MODEL_CHANGED -> KernelEvent.ModelChanged(env.sessionId, str(p, "fromModelId"), str(p, "toModelId"))
            KernelEventTypes.TURN_ENDED -> KernelEvent.TurnEnded(
                env.sessionId,
                RunId(str(p, "runId")),
                str(p, "reason"),
                opt(p, "messageId"),
                KernelWireStatsCodec.decodeUsage(p["usage"]),
                opt(p, "replyId"),
            )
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

    // ---- part 编解码（八型；未知 type 解码侧跳过）已拆至同包 KernelWireParts.kt（守 300 硬门）----

    // ---- 历史编解码（消息最小形状：id/role/parts/slotId/slotOrder——组装面只消费这些）----

    private fun encodeHistory(history: List<ChatMessage>): JsonArray = buildJsonArray {
        history.forEach { m ->
            add(
                obj {
                    put("id", m.id)
                    put("role", m.role.name)
                    put("parts", encodeParts(m.parts))
                    m.slotId?.let { put("slotId", it) }
                    if (m.slotOrder != 0L) put("slotOrder", m.slotOrder)
                },
            )
        }
    }

    private fun decodeHistory(element: kotlinx.serialization.json.JsonElement?): List<ChatMessage> =
        element?.jsonArray?.mapNotNull { row ->
            runCatching {
                val o = row.jsonObject
                val parsedRole = when (str(o, "role").trim().lowercase(java.util.Locale.ROOT)) {
                    "user" -> ChatRole.User
                    "assistant" -> ChatRole.Assistant
                    else -> error("unknown role")
                }
                ChatMessage(
                    id = str(o, "id"),
                    role = parsedRole,
                    parts = decodeParts(o["parts"]),
                    slotId = opt(o, "slotId"),
                    slotOrder = o["slotOrder"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
                )
            }.getOrNull()
        }.orEmpty()

    // ---- 实时统计编解码（LiveStats 载荷）已拆至同包 KernelWireStatsCodec.kt（守 300 硬门）----

    // ---- 小工具（internal：同包拆件 KernelWireParts/StatsCodec 复用）----

    internal fun obj(block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject(block)

    internal fun str(o: JsonObject, key: String): String = o[key]!!.jsonPrimitive.content

    internal fun opt(o: JsonObject, key: String): String? = o[key]?.jsonPrimitive?.content

    internal fun int(o: JsonObject, key: String): Int = o[key]!!.jsonPrimitive.content.toInt()

    internal fun long(o: JsonObject, key: String): Long = o[key]!!.jsonPrimitive.longOrNull ?: 0L

    internal fun optLong(o: JsonObject, key: String): Long? = o[key]?.jsonPrimitive?.longOrNull

    internal fun bool(o: JsonObject, key: String): Boolean? = o[key]?.jsonPrimitive?.booleanOrNull
}

package com.mine.mio.core.kernel

import com.mine.mio.core.agent.PendingInput
import com.mine.mio.core.kernel.wire.KernelWire
import com.mine.mio.core.kernel.wire.encodeParts
import com.mine.mio.core.model.RunSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun inboxToJson(sessionId: String, items: List<PendingInput>): String = buildJsonObject {
    put("sessionId", JsonPrimitive(sessionId))
    put("items", buildJsonArray {
        items.forEach { item ->
            add(buildJsonObject {
                put("id", JsonPrimitive(item.id))
                put("kind", JsonPrimitive(item.kind.name))
                put("preview", JsonPrimitive(item.preview))
                put("role", JsonPrimitive(item.message.role))
                put("texts", JsonArray(item.message.texts.map { JsonPrimitive(it) }))
                put("images", JsonArray(item.message.images.map { JsonPrimitive(it.url) }))
                put("source", JsonPrimitive(item.source.name))
                item.handoffRunId?.let { put("handoffRunId", JsonPrimitive(it)) }
                item.automationTaskId?.let { put("automationTaskId", JsonPrimitive(it)) }
                item.workspaceBindingId?.let { put("workspaceBindingId", JsonPrimitive(it)) }
                if (item.source == RunSource.SCHEDULE) {
                    item.runId?.let { put("runId", JsonPrimitive(it)) }
                }
                // A2：原始 parts 全量落盘（八型编解码复用 KernelWireParts）——重启恢复后
                // Document 附件卡原样回读，不再退化为 Text+Image；null（无 parts）不写字段，
                // 回读侧缺席 = null 走兜底重建。
                item.parts?.let { put("parts", KernelWire.encodeParts(it)) }
            })
        }
    })
}.toString()

internal fun goalToJson(sessionId: String, goal: com.mine.mio.core.model.Goal): String = buildJsonObject {
    put("sessionId", JsonPrimitive(sessionId))
    put("text", JsonPrimitive(goal.text))
    put("status", JsonPrimitive(goal.status.name))
    put("turnCount", JsonPrimitive(goal.turnCount))
    put("maxTurns", JsonPrimitive(goal.maxTurns))
    goal.completedAt?.let { put("completedAt", JsonPrimitive(it)) }
}.toString()

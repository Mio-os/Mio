package com.mine.minechat.core.session

import com.mine.minechat.core.model.PromptMessage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

// prompt 快照唯一编码器：List<PromptMessage> → 稳定 JSON 文本（同一批消息逐字节一致，重放判据）。
object PromptCodec {

    fun encode(messages: List<PromptMessage>): String =
        buildJsonArray { messages.forEach { add(message(it)) } }.toString()

    private fun message(m: PromptMessage): JsonObject = buildJsonObject {
        put("role", m.role)
        putJsonArray("texts") { m.texts.forEach { add(it) } }
        put("images", m.images.size)
        if (m.videos.isNotEmpty()) put("videos", m.videos.size)
        putJsonArray("toolCalls") {
            m.toolCalls.forEach { call ->
                addJsonObject {
                    put("id", call.id)
                    put("name", call.name)
                    put("arguments", call.arguments.toString())
                }
            }
        }
        put("toolCallId", m.toolCallId)
        put("toolName", m.toolName)
        // 块序只记类名序列（协议无关）；空 = 该协议不要求保序
        put("blockOrder", m.blockOrder.joinToString(",") { it.name })
        put("nativeBlocks", m.nativeBlocks.size)
    }
}
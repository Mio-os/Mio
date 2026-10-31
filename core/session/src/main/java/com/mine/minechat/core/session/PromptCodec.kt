package com.mine.minechat.core.session

import com.mine.minechat.core.model.PromptMessage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * `List<PromptMessage>` → **稳定 JSON 文本**（prompt 快照的唯一编码器）。
 *
 * 为什么不用 `@Serializable`：`PromptMessage` 里带协议专有块（Claude 的 thinking+signature 等），
 * 直接序列化会把「某一家协议的内部形状」写死进日志格式；而日志要跨协议、跨版本读。
 * 这里只抽**与协议无关的语义列**（角色 / 文本 / 图片数 / 工具调用 / 调用 id / 块序），
 * 逐字段显式写明 ⇒ 编码稳定、可 diff、可跨版本。
 *
 * **稳定性是契约**：同一批消息必须逐字节编出同一串（M0 重放等价的判据）。
 */
object PromptCodec {

    fun encode(messages: List<PromptMessage>): String =
        buildJsonArray { messages.forEach { add(message(it)) } }.toString()

    private fun message(m: PromptMessage): JsonObject = buildJsonObject {
        put("role", m.role)
        putJsonArray("texts") { m.texts.forEach { add(it) } }
        put("images", m.images.size)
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
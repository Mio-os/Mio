package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.BlockKind
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ProviderType
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// Claude assistant 消息 content 数组的组装（块序保真是 Claude 协议最硬的约束）

// assistant 消息的 content 数组：按 blockOrder 原样回放块序列；blockOrder 为空时退回「专有块 → 正文 → 工具」
internal fun claudeAssistantContent(m: PromptMessage): JsonArray = buildJsonArray {
    val natives = m.nativeBlocks.filter { it.protocol == ProviderType.Claude }
    var ti = 0
    var ci = 0
    var ni = 0
    fun emitText() {
        if (ti < m.texts.size) {
            add(buildJsonObject { put("type", "text"); put("text", m.texts[ti]) })
            ti++
        }
    }
    fun emitTool() {
        if (ci < m.toolCalls.size) {
            val tc = m.toolCalls[ci]
            add(buildJsonObject {
                put("type", "tool_use")
                put("id", tc.id)
                put("name", tc.name)
                put("input", tc.arguments)
            })
            ci++
        }
    }
    fun emitNative() {
        if (ni < natives.size) {
            add(natives[ni].payload)
            ni++
        }
    }
    if (m.blockOrder.isEmpty()) {
        natives.forEach { add(it.payload) }
        m.texts.forEach { emitText() }
        m.toolCalls.forEach { emitTool() }
    } else {
        m.blockOrder.forEach { kind ->
            when (kind) {
                BlockKind.NATIVE -> emitNative()
                BlockKind.TEXT -> emitText()
                BlockKind.TOOL -> emitTool()
            }
        }
        // 兜底：顺序表未覆盖到的尾块仍须发出
        while (ni < natives.size) emitNative()
        while (ti < m.texts.size) emitText()
        while (ci < m.toolCalls.size) emitTool()
    }
}

// 把 Claude 专有块累积器封成可回传的 NativeBlock（无签名者返回 null）；
// thinking → {type, thinking, signature}，redacted_thinking → {type, data}
internal fun claudeNativeBlockOf(acc: NativeBlockAcc): com.mine.minechat.core.model.NativeBlock? {
    val type = acc.type ?: return null
    val signature = acc.signature
    if (signature.isNullOrEmpty()) return null
    val payload = buildJsonObject {
        put("type", kotlinx.serialization.json.JsonPrimitive(type))
        if (type == "redacted_thinking") {
            put("data", kotlinx.serialization.json.JsonPrimitive(signature))
        } else {
            put("thinking", kotlinx.serialization.json.JsonPrimitive(acc.text.toString()))
            put("signature", kotlinx.serialization.json.JsonPrimitive(signature))
        }
    }
    return com.mine.minechat.core.model.NativeBlock(ProviderType.Claude, payload)
}
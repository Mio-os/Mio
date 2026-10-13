package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.BlockKind
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ProviderType
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * Claude assistant 消息 content 数组的组装（自 ClaudeStreamFormat 拆出，2026-10-13）。
 *
 * 拆出的理由：**块序保真**是 Claude 协议最硬的一条约束，逻辑本身值得单独成文件被读、被测；
 * 且 ClaudeStreamFormat 已顶到单 .kt 300 行硬门（见 ops.md §4）。
 *
 * 官方原文（Thinking 页「Preserving thinking blocks」）：
 *   "Within the latest assistant message, the sequence of consecutive thinking blocks must match
 *    what the model generated in the original request: you can't rearrange, edit, or partially
 *    drop them. This includes redacted_thinking blocks."
 *   "Pass every thinking block back to the API complete and unmodified, alongside the tool_use
 *    block it accompanied."
 */

/**
 * assistant 消息的 content 数组，**按 [PromptMessage.blockOrder] 原样回放块序列**。
 *
 * 为什么不能按类型分组输出：`text, thinking, tool_use` 这类交错回合下，分组会把它改写成
 * `thinking, text, tool_use`，即官方明禁的「rearrange」⇒ 400。故顺序单独存、原样回放。
 *
 * [PromptMessage.blockOrder] 为空（历史消息 / 非流式来源 / OpenAI·Gemini 侧构造）时，
 * 退回「专有块 → 正文 → 工具」的稳妥顺序：这恰是 Claude 的典型产出序（先思考、再说话、再调工具）。
 *
 * 回放用**按类游标**推进：同类块之间的相对顺序由各自列表的追加顺序天然保序，
 * 故粗粒度 kind 序列足以精确还原（无需给每个块存全局下标）。
 */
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
        // 兜底：顺序表未覆盖到的尾块仍须发出（否则即「partially drop」，同样违规）
        while (ni < natives.size) emitNative()
        while (ti < m.texts.size) emitText()
        while (ci < m.toolCalls.size) emitTool()
    }
}

/**
 * 把 Claude 专有块累积器封成可回传的 [com.mine.minechat.core.model.NativeBlock]
 * （**无签名者返回 null**——回传无意义且会 400）。
 *
 * 单独成函数而非内联在主干：这是「收 → 存 → 发」链路中间那一环，最容易被漏测
 * （收侧字段对、发侧透传对，但中间重建 payload 时写错键名/漏字段，两头测试都发现不了）。
 *
 * 两种块形态不同，不可混用：
 *  - `thinking` → `{type, thinking, signature}`（签名是加密串，文本是摘要或空串）
 *  - `redacted_thinking` → `{type, data}`（密文在 `data`，**没有** signature/thinking 字段）
 */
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
package com.mine.minechat.core.network.chat

// 各 wire 格式 delta 内容路由（思考+正文分流）的唯一权威源，按接口格式分节；
// StreamFormat.parseDelta 只解析 payload 后委托本文件。新变体 = 加一条探测 + 一条样本单测。

import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.network.util.jsonArrayOrNull
import com.mine.minechat.core.network.util.jsonObjectOrNull
import com.mine.minechat.core.network.util.jsonPrimitiveOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

// ── OpenAI Chat Completions：delta 内容路由 ──
// 思考兄弟字段按序探测：reasoning_content（DeepSeek 系）→ reasoning（OpenRouter 等网关）
internal fun openAiDeltaEvents(delta: JsonObject): List<ChatStreamEvent> {
    val reasoning = delta["reasoning_content"]?.jsonPrimitiveOrNull?.contentOrNull
        ?: delta["reasoning"]?.jsonPrimitiveOrNull?.contentOrNull
    return buildList {
        if (!reasoning.isNullOrBlank()) add(ChatStreamEvent.ThinkingDelta(reasoning))
        addAll(openAiContentEvents(delta["content"]))
    }
}

// content 按形状分流：数组 = Mistral 块列表；字符串 = 正文
private fun openAiContentEvents(content: JsonElement?): List<ChatStreamEvent> = when (content) {
    is JsonArray -> content.flatMap { openAiChunkEvents(it) }
    is JsonPrimitive -> content.contentOrNull?.takeIf { it.isNotEmpty() }
        ?.let { listOf(ChatStreamEvent.TextDelta(it)) } ?: emptyList()
    else -> emptyList()
}

// Mistral 块：thinking 块取 thinking[].text，text 块取 text；其余块类型跳过
private fun openAiChunkEvents(chunk: JsonElement): List<ChatStreamEvent> {
    val c = chunk.jsonObjectOrNull ?: return emptyList()
    return when (c["type"]?.jsonPrimitiveOrNull?.contentOrNull) {
        "thinking" -> c["thinking"]?.jsonArrayOrNull.orEmpty().mapNotNull { inner ->
            inner.jsonObjectOrNull?.get("text")?.jsonPrimitiveOrNull?.contentOrNull
                ?.takeIf { it.isNotBlank() }?.let { ChatStreamEvent.ThinkingDelta(it) }
        }
        "text" -> c["text"]?.jsonPrimitiveOrNull?.contentOrNull
            ?.takeIf { it.isNotEmpty() }?.let { listOf(ChatStreamEvent.TextDelta(it)) } ?: emptyList()
        else -> emptyList()
    }
}

// ── OpenAI Responses：思考事件 ──
// 思考事件 type 收口在此；非思考事件返回 null 交回格式侧继续分派
internal fun openAiResponsesThinkingDelta(obj: JsonObject): List<ChatStreamEvent>? {
    val delta = when (obj.string("type")) {
        "response.reasoning_summary_text.delta", "response.reasoning_text.delta" ->
            obj["delta"]?.jsonPrimitiveOrNull?.contentOrNull
        else -> return null
    }
    return if (delta.isNullOrBlank()) emptyList() else listOf(ChatStreamEvent.ThinkingDelta(delta))
}

// ── Gemini：part 内容路由 ──
// thought 字符串形（3 系）即思考增量；thought 布尔形（2.5）时 text 本身是思考
internal fun geminiPartEvents(p: JsonObject): List<ChatStreamEvent> {
    val text = p["text"]?.jsonPrimitiveOrNull?.contentOrNull
    val thought = p["thought"]?.jsonPrimitiveOrNull
    val thoughtText = thought?.takeIf { it.booleanOrNull == null }?.contentOrNull
    val thoughtFlag = thought?.booleanOrNull == true
    return when {
        !thoughtText.isNullOrBlank() -> {
            // TODO(debug) 复现取证（结案后删）：Gemini 思考增量原文
            MineLog.w(
                "ThinkProbe",
                "Gemini思考增量 len=${thoughtText.length} 尾换行=${trailingNl(thoughtText)} 原文=[${esc(thoughtText)}]",
            )
            listOf(ChatStreamEvent.ThinkingDelta(thoughtText))
        }
        text == null -> emptyList()
        thoughtFlag -> {
            if (text.isBlank()) return emptyList()
            // TODO(debug) 复现取证（结案后删）：Gemini 思考增量原文
            MineLog.w(
                "ThinkProbe",
                "Gemini思考(布尔) len=${text.length} 尾换行=${trailingNl(text)} 原文=[${esc(text)}]",
            )
            listOf(ChatStreamEvent.ThinkingDelta(text))
        }
        else -> listOf(ChatStreamEvent.TextDelta(text))
    }
}

// ── Claude：不在本表 ──
// Claude 思考是块通道（ClaudeStreamFormat.accumulateNativeBlocks 拼块 +
// ClaudeContentBlocks.claudeNativeBlockOf 封块回传，签名须原样回传），非字段探测。

// TODO(debug) 取证辅助（结案后删）：尾换行计数
private fun trailingNl(s: String): Int {
    var n = 0
    for (i in s.indices.reversed()) {
        val c = s[i]
        if (c == '\n') n++ else if (c == ' ' || c == '\t' || c == '\r') continue else break
    }
    return n
}

// TODO(debug) 取证辅助（结案后删）：可见化换行/制表
private fun esc(s: String): String = s
    .replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

// 取字符串字段（null/类型不符 → null）
internal fun JsonObject.string(key: String): String? =
    this[key]?.jsonPrimitiveOrNull?.contentOrNull

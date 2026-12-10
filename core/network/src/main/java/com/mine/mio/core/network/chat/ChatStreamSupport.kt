package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.network.util.jsonObjectOrNull
import com.mine.mio.core.network.util.jsonPrimitiveOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

// ── 协议终态判定与流尾工具参数整批校验 ──

internal fun streamEnd(reason: String?, successfulReasons: Set<String>): ChatStreamEvent? =
    reason?.takeIf(String::isNotEmpty)?.let {
        if (it in successfulReasons) ChatStreamEvent.Done() else incompleteStream(it)
    }

internal fun incompleteStream(reason: String) = ChatStreamEvent.Failed("生成未完成（$reason）")

// 仅在成功终态后调用；整批参数校验通过才允许发出任何 ToolCalls。
internal fun completedToolCalls(accumulated: Map<Int, ToolCallAcc>): Result<List<ToolCall>> = runCatching {
    accumulated.mapNotNull { (index, acc) ->
        val name = acc.name.orEmpty()
        if (name.isBlank()) return@mapNotNull null
        val raw = acc.arguments.toString()
        val arguments = if (raw.isBlank()) buildJsonObject { } else {
            requireNotNull(runCatching { streamJson.parseToJsonElement(raw).jsonObjectOrNull }.getOrNull()) {
                "工具调用「$name」参数 JSON 不完整或格式错误"
            }
        }
        ToolCall(acc.id ?: "call_$index", name, arguments, acc.thoughtSignature)
    }
}

// ── Claude 思考类 beta 能力 → anthropic-beta 头的配对推导 ──

internal object ClaudeBetaHeaders {

    // 思考块前缀绑定 + input_transformations 回执
    const val BLOCK_BINDING = "thinking-binding-controls-2026-08-01"

    // display:"updates"（思考块当进度更新渲染）所需
    const val DISPLAY_UPDATES = "thinking-display-updates-2026-08-18"

    // 按 extraBody（用户模板渲染片段）推导所需 beta 头；判据只看字段在不在，一个都不需要 → null
    fun of(extraBody: JsonObject?): String? {
        val thinking = extraBody?.get("thinking")?.jsonObjectOrNull ?: return null
        val tokens = buildList {
            if (thinking["block_binding"]?.jsonObjectOrNull != null) add(BLOCK_BINDING)
            if (thinking["display"]?.jsonPrimitiveOrNull?.contentOrNull == "updates") add(DISPLAY_UPDATES)
        }
        return if (tokens.isEmpty()) null else tokens.joinToString(",")
    }
}

// ── 系统提示词前缀拆分（仅抽提对话历史前的连续 system/developer，尾部原位转 <system-reminder> 保 KV 缓存） ──

internal data class PartitionedSystemPrompt(
    val leadingSystem: String,
    val conversation: List<IndexedPromptMessage>,
)

internal data class IndexedPromptMessage(
    val originalIndex: Int,
    val message: PromptMessage,
)

internal fun isSystemRole(role: String): Boolean = role == "system" || role == "developer"

internal fun partitionLeadingSystem(messages: List<PromptMessage>): PartitionedSystemPrompt {
    val firstConversation = messages.indexOfFirst { !isSystemRole(it.role) }
    if (firstConversation == -1) {
        val leading = messages.joinToString("\n") { it.texts.joinToString("\n") }
        return PartitionedSystemPrompt(leadingSystem = leading, conversation = emptyList())
    }
    val leading = messages.subList(0, firstConversation)
        .joinToString("\n") { it.texts.joinToString("\n") }
    val conversation = buildList(messages.size - firstConversation) {
        for (idx in firstConversation until messages.size) {
            val m = messages[idx]
            if (isSystemRole(m.role)) {
                val reminder = wrapInlineSystemReminder(m.texts)
                if (reminder != null) {
                    add(IndexedPromptMessage(idx, PromptMessage(role = "user", texts = listOf(reminder))))
                }
            } else {
                add(IndexedPromptMessage(idx, m))
            }
        }
    }
    return PartitionedSystemPrompt(leadingSystem = leading, conversation = conversation)
}

internal fun wrapInlineSystemReminder(texts: List<String>): String? {
    val joined = texts.joinToString("\n").trim()
    if (joined.isEmpty()) return null
    return if (joined.startsWith("<system-reminder>") && joined.endsWith("</system-reminder>")) {
        joined
    } else {
        "<system-reminder>\n$joined\n</system-reminder>"
    }
}

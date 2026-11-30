package com.mine.mio.core.network.chat

import com.mine.mio.core.model.PromptMessage

// 仅抽提对话历史之前的连续 system/developer 作为顶层系统指令；
// 出现在对话历史之后的尾部/中间 system/developer 留在原位转为 <system-reminder> 的 user 块，
// 避免把动态尾部预设抽回顶层破坏 KV 缓存前缀，并由格式化器合并相邻 user 防止 Claude/Gemini 400。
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

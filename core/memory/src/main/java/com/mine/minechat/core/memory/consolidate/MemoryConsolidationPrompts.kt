package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart

internal object MemoryConsolidationPrompts {
    fun conversation(messages: List<ChatMessage>) = buildString {
        appendLine("整理本会话。先读三层已有记忆，再按预设归档。写入时 source 填证据编号。")
        if (messages.isEmpty()) appendLine("所选范围没有已完成的对话，请核对已有记忆文件。依据用已读文件的 source 标识。")
        messages.forEachIndexed { index, message ->
            val excerpt = message.parts.filterIsInstance<ChatMessagePart.Text>().firstOrNull()?.content.orEmpty()
            appendLine("[${index + 1}] ${message.role} ${excerpt.take(100)}（原消息时间 ${java.time.Instant.ofEpochMilli(message.createdAt)}）")
        }
    }
    const val FILES = "整理当前范围已保存的记忆。先列清单并读相关文件。以已读文件的 source 标识作为依据，合并等价条目并保留局部例外。"
}

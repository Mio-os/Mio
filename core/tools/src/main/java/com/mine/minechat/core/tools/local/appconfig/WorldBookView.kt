package com.mine.minechat.core.tools.local.appconfig

import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry

// 世界书渲染：头 + 条目摘要；正文按需（includeAll = 全量，onlyEntryId = 单条），避免出口截断。
internal fun renderBook(book: WorldBook, includeAll: Boolean, onlyEntryId: String?): String = buildString {
    appendLine(
        "世界书 ${book.id}｜${book.name}｜" +
            (if (book.ownerAssistantId == null) "全局" else "私有(${book.ownerAssistantId})") +
            "｜enabled=${book.enabled}｜${book.entries.size} 条",
    )
    book.entries.sortedBy { it.sortOrder }.forEach { e -> appendLine(summaryOf(e)) }
    when {
        onlyEntryId != null -> {
            val e = book.entries.firstOrNull { it.entryId == onlyEntryId }
            appendLine(
                if (e == null) "\n（未找到条目 $onlyEntryId）"
                else "\n—— 条目 ${e.entryId} 正文 ——\n${e.content.ifBlank { "（空）" }}",
            )
        }
        includeAll -> book.entries.forEach { e ->
            appendLine("\n—— ${e.entryId}（${e.title.ifBlank { "无题" }}）——\n${e.content.ifBlank { "（空）" }}")
        }
    }
}

private fun summaryOf(e: WorldBookEntry): String =
    "· ${e.entryId}｜${e.title.ifBlank { "无题" }}｜keys=${e.keys.joinToString(",").ifBlank { "-" }}" +
        "｜pos=${e.position.name}｜enabled=${e.enabled}｜constant=${e.constant}" +
        "｜sort=${e.sortOrder}｜正文 ${e.content.length} 字"
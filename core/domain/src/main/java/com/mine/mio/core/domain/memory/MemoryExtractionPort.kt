package com.mine.mio.core.domain.memory

import com.mine.mio.core.model.ChatMessage

// 记忆后台提取端口：管理单会话提取游标、已遗忘来源排除与原子批次落盘，彻底解耦于通用自动化。
interface MemoryExtractionPort {
    suspend fun getCursor(sessionId: String): String?
    suspend fun setCursor(sessionId: String, messageId: String, timestamp: Long = System.currentTimeMillis())
    suspend fun clearCursor(sessionId: String)
    suspend fun forgottenSources(sessionId: String): Set<String>
    suspend fun sweepExpired(cutoff: Long)

    // 在独立事务批次内运行受限记忆提取；shouldCommit 为 true 时原子提交本批修改并落变更日志。
    suspend fun <T> runBatch(
        batchId: String,
        sessionId: String,
        assistantId: String,
        messages: List<ChatMessage>,
        shouldCommit: (T) -> Boolean,
        block: suspend () -> T,
    ): T
}

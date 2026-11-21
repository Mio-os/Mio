package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.core.model.TokenUsage
import java.util.UUID

// 沉淀 run 工厂与 MEMORY 会话锚（会话路/全局路共用）。

// 跳过 run（不进历史账本，只进状态面）
internal fun skippedRun(scope: MemoryScope, started: Long, reason: String) = MemoryConsolidationRun(
    scope = scope,
    finishedAt = System.currentTimeMillis(),
    fullReview = false,
    durationMs = System.currentTimeMillis() - started,
    skippedReason = reason,
)

// 失败 run（进历史账本，带可读原因）
internal fun failedRun(scope: MemoryScope, started: Long, reason: String) = MemoryConsolidationRun(
    scope = scope,
    finishedAt = System.currentTimeMillis(),
    fullReview = false,
    error = reason,
    durationMs = System.currentTimeMillis() - started,
)

// 手动整理会话继承来源配置。
internal suspend fun createMemorySession(
    sessionRepo: SessionRepository,
    assistantId: String,
    parentSessionId: String,
    depth: Int,
    modelId: String?,
    config: SessionConfig,
): String {
    val id = UUID.randomUUID().toString()
    val session = ChatSession(
        id = id,
        title = "整理记忆",
        assistantId = assistantId,
        modelId = modelId?.takeIf { it.isNotBlank() },
        parentSessionId = parentSessionId,
        sessionType = SessionType.MEMORY,
        depth = depth,
    )
    sessionRepo.upsert(session.copy(config = AgentConfigResolver.forDelegation(config, modelId)))
    return id
}

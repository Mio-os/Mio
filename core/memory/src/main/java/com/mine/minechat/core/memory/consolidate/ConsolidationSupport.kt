package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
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

// MEMORY 会话：框架派发后台子代理的过程载体（父级回传恒 null；TTL 24h 即弃 = 可修正窗口）；
// config 只挂记忆工具组——续话轮（跟子代理一样可续）经正常管线解析即得记忆工具，可口头纠偏重整。
internal suspend fun createMemorySession(
    sessionRepo: SessionRepository,
    assistantId: String,
    parentSessionId: String?,
    depth: Int,
    modelId: String?,
): String {
    val id = UUID.randomUUID().toString()
    sessionRepo.upsert(
        ChatSession(
            id = id,
            title = if (parentSessionId == null) "全局记忆沉淀" else "记忆沉淀",
            assistantId = assistantId,
            modelId = modelId?.takeIf { it.isNotBlank() },
            parentSessionId = parentSessionId,
            sessionType = SessionType.MEMORY,
            depth = depth,
            config = SessionConfig(localTools = listOf(MEMORY_TOOL_ID)),
        ),
    )
    return id
}

// 助手动档聚合行：一次批量触发的总账（首错入 error；usage 求和；跳过 run 不进账）
internal fun aggregateAssistantRun(assistantId: String, runs: List<MemoryConsolidationRun>, batchStarted: Long) =
    MemoryConsolidationRun(
        scope = MemoryScope.assistant(assistantId),
        finishedAt = System.currentTimeMillis(),
        fullReview = false,
        changedFiles = runs.flatMap { it.changedFiles }.distinct(),
        deletedFiles = runs.flatMap { it.deletedFiles }.distinct(),
        durationMs = System.currentTimeMillis() - batchStarted,
        error = runs.firstOrNull { it.error != null }?.error,
        usage = runs.mapNotNull { it.usage }.takeIf { it.isNotEmpty() }?.let { usages ->
            TokenUsage(
                promptTokens = usages.sumOf { it.promptTokens },
                cachedTokens = usages.sumOf { it.cachedTokens },
                completionTokens = usages.sumOf { it.completionTokens },
            )
        },
    )

package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.domain.session.SessionTurnResult
import com.mine.minechat.core.domain.session.SessionTurnService
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.store.recordProgress
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import kotlinx.coroutines.CompletableDeferred

// 沉淀派发桥（2026-11-09 派发统一立法的核心件）：把「在 MEMORY 会话里跑一轮主聊天生成」桥接成
// suspend 的 MemoryConsolidationRun。落库口径 = 主管线普通消息树（一轮一条助手消息，parts 累积），
// 过程可回看走子会话本体；usage/终稿从 SessionTurnResult 透传，变更文件账从工具行解析。
// ⚠ turns 必须走 Lazy：SessionTurnService → HeadlessTurnRunner → ChatGenerationHost →（构造期）ToolCatalog
// → AgentRunTool(turns) 回到 SessionTurnService 是一条真实构造环——eager 解析会在冷启动
// （BootstrapService → 调度器 → consolidator）把 ChatGenerationHost 在半成品期拉进环里 StackOverflow；
// 派发时才求值，彼时宿主早已就绪（与 ChatModule「Lazy 断构造环」同款纪律）。
internal class MemoryTurnDispatcher(
    private val progressDao: MemoryProgressDao,
    private val turns: Lazy<SessionTurnService>,
) {

    // 在 memorySessionId 里发一轮任务并等终局；生成服务拒收 = 可读失败行（调用方自决是否撤子会话）。
    suspend fun dispatch(
        scope: MemoryScope,
        started: Long,
        fullReview: Boolean,
        memorySessionId: String,
        modelId: String?,
        task: String,
        progressMessageIds: List<String>,
    ): MemoryConsolidationRun {
        val done = CompletableDeferred<SessionTurnResult>()
        val accepted = turns.value.start(
            SessionTurnRequest(
                sessionId = memorySessionId,
                input = listOf(ChatMessagePart.Text(task)),
                modelId = modelId?.takeIf { it.isNotBlank() },
                onFinished = { result -> done.complete(result) },
            ),
        )
        if (!accepted) return failedRun(scope, started, "生成服务未装配或子会话已在运行。")
        return finalize(scope, started, fullReview, done.await(), progressMessageIds)
    }

    // 终局 → run 行：失败/中止不写进度（下次连同新轮次重试）；成功才记账。
    private suspend fun finalize(
        scope: MemoryScope,
        started: Long,
        fullReview: Boolean,
        result: SessionTurnResult,
        progressMessageIds: List<String>,
    ): MemoryConsolidationRun = when (result.status) {
        SessionTurnResult.Status.FAILED -> failedRun(scope, started, result.error ?: "生成失败。")
        SessionTurnResult.Status.ABORTED -> failedRun(scope, started, "已被停止。")
        SessionTurnResult.Status.COMPLETED -> {
            val changed = mutableListOf<String>()
            val deleted = mutableListOf<String>()
            result.parts.filterIsInstance<ChatMessagePart.Tool>().forEach { part ->
                parseMutation(part.content)?.let { if (it.deleted) deleted += it.name else changed += it.name }
            }
            recordProgress(progressDao, scope, progressMessageIds)
            MemoryConsolidationRun(
                scope = scope,
                finishedAt = System.currentTimeMillis(),
                fullReview = fullReview,
                changedFiles = changed.distinct(),
                deletedFiles = deleted.distinct(),
                durationMs = System.currentTimeMillis() - started,
                usage = result.usage,
            )
        }
    }

    // 工具成功行 → 变更文件名（「已写入 名（version）」/「已删除 名」形态匹配）。
    private data class FileMutation(val name: String, val deleted: Boolean)

    private fun parseMutation(resultText: String): FileMutation? {
        val wrote = resultText.startsWith("已写入 ")
        val deleted = resultText.startsWith("已删除 ")
        if (!wrote && !deleted) return null
        val name = resultText.substringAfter(' ').substringBefore("（").trim()
        if (name.isEmpty()) return null
        return FileMutation(name, deleted)
    }
}

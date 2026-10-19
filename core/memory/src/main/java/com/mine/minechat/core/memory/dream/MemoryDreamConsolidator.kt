package com.mine.minechat.core.memory.dream

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.store.recordProgress
import com.mine.minechat.core.memory.tool.NoSceneResolver
import com.mine.minechat.core.memory.tool.PinnedAssistantResolver
import com.mine.minechat.core.memory.tool.PinnedSceneResolver
import com.mine.minechat.core.memory.tool.memoryAutoTools
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryDreamRun
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.ToolCall
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 做梦整理器（方案 §3.6）：单域 Mutex 内的 mini agent 回环——
 * domain 纪律 prompt + 工具（自动摘 delete）→ ChatStreamRepository.stream →
 * 收 ToolCalls → 本地 invoke → role=tool 回填 → 再请求；≤32 步；成功才写进度行。
 *
 * 模型 = 会话当前模型（须 TOOL 能力 + OpenAI 兼容 wire，否则跳过 + 可读原因；方案 §3.6）。
 * dream 消息 ephemeral 不落库；memory.db 只落进度行与产物。
 * 失败不自动重试——scheduler 的 failed 标记决定下次触发（新内容或手动）。
 */
internal class MemoryDreamConsolidator(
    private val memoryRepo: MemoryRepository,
    private val progressDao: MemoryProgressDao,
    private val messageRepo: MessageRepository,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    private val streamRepo: ChatStreamRepository,
) {
    companion object {
        /** 整理步数上限（方案 §3.10）。 */
        const val MAX_STEPS = 32
    }

    private val scopeLocks = mutableMapOf<String, Mutex>()
    private val agentLoop = DreamAgentLoop(streamRepo, memoryRepo, progressDao)

    /** SESSION 域整理（单会话，≤12 轮）。 */
    suspend fun consolidateSession(sessionId: String): MemoryDreamRun = withScopeLock("SESSION:$sessionId") {
        val started = System.currentTimeMillis()
        val session = sessionRepo.getById(sessionId)
        if (session == null) return@withScopeLock failedRun(MemoryScope.session(sessionId), started, "会话不存在（可能已删除）。")
        val assistant = assistantRepo.getById(session.assistantId)
        val prepared = runCatching {
            val timeline = messageRepo.getTimeline(sessionId)
            val consolidated = progressDao.getConsolidatedMessageIds("SESSION", sessionId).toSet()
            val pendingMessages = capToTurnBudget(computePendingMessages(timeline.messages, consolidated))
            val card = memoryRepo.readSceneCard(sessionId, timeline.messages.map { it.id }.toSet())
            Triple(
                MemoryDreamPrompts.SESSION_SYSTEM,
                MemoryDreamPrompts.sessionUserPrompt(card?.content, renderTranscript(sessionId, pendingMessages)),
                pendingMessages,
            )
        }.getOrElse { return@withScopeLock failedRun(MemoryScope.session(sessionId), started, "读取会话数据失败：${it.message}") }
        val (system, userPrompt, pending) = prepared

        if (pending.isEmpty()) return@withScopeLock skippedRun(MemoryScope.session(sessionId), started)

        val modelContext = resolveDreamModel(modelRepo, providerRepo, session.modelId ?: assistant?.modelId)
        if (modelContext.error != null) {
            return@withScopeLock failedRun(MemoryScope.session(sessionId), started, modelContext.error)
        }

        val tools = memoryAutoTools(PinnedSceneResolver(sessionId, messageRepo), memoryRepo)
        agentLoop.run(
            DreamLoopRequest(
                scope = MemoryScope.session(sessionId),
                started = started,
                fullReview = false,
                system = system,
                userPrompt = userPrompt,
                modelContext = modelContext,
                tools = tools,
                progressMessageIds = pending.map { it.id },
            ),
        )
    }

    /** GLOBAL 域整理（勾组助手全部会话，≤8 会话/批）。[fullReview] = 手动「立即整理」全库检查。 */
    suspend fun consolidateGlobal(fullReview: Boolean): MemoryDreamRun = withScopeLock("GLOBAL") {
        val started = System.currentTimeMillis()
        val scope = MemoryScope.global()
        // 喂料：勾了记忆组的助手的会话（按最后活跃倒序 ≤8）
        val sessions = runCatching {
            assistantRepo.assistantsNow()
                .filter { it.localTools.contains(MEMORY_TOOL_ID) }
                .flatMap { assistant -> sessionRepo.observeByAssistant(assistant.id).firstOrNull().orEmpty() }
                .sortedByDescending { it.updatedAt }
                .take(MemoryDreamBudget.MAX_CONVERSATIONS_PER_RUN)
        }.getOrElse { return@withScopeLock failedRun(scope, started, "读取会话列表失败：${it.message}") }

        val prepared = prepareRun(scope, sessions, "GLOBAL", "") { session ->
            sessionRepo.getById(session.id)?.assistantId?.let { assistantRepo.getById(it)?.modelId }
        }
            ?: return@withScopeLock skippedRun(scope, started)
        if (!fullReview && !prepared.hasPending) return@withScopeLock skippedRun(scope, started)
        // 模型取自首个有待整理内容的会话（其当前模型），回退其助手默认模型
        val modelId = prepared.feedAssistantModelId ?: prepared.fallbackModelId
        val modelContext = resolveDreamModel(modelRepo, providerRepo, modelId)
        if (modelContext.error != null) return@withScopeLock failedRun(scope, started, modelContext.error)

        val tools = memoryAutoTools(NoSceneResolver, memoryRepo)
        agentLoop.run(
            DreamLoopRequest(
                scope = scope,
                started = started,
                fullReview = fullReview,
                system = MemoryDreamPrompts.GLOBAL_SYSTEM,
                userPrompt = MemoryDreamPrompts.globalUserPrompt(prepared.listing, prepared.transcripts, fullReview),
                modelContext = modelContext,
                tools = tools,
                progressMessageIds = prepared.progressMessageIds,
            ),
        )
    }

    /** ASSISTANT 域整理（M2 方案 M2-3）：该助手勾组的会话，≤8/批；进度键 = ASSISTANT:assistantId。 */
    suspend fun consolidateAssistant(assistantId: String): MemoryDreamRun = withScopeLock("ASSISTANT:$assistantId") {
        val started = System.currentTimeMillis()
        val scope = MemoryScope.assistant(assistantId)
        val assistant = assistantRepo.getById(assistantId)
            ?: return@withScopeLock failedRun(scope, started, "助手不存在（可能已删除）。")
        if (MEMORY_TOOL_ID !in assistant.localTools) return@withScopeLock skippedRun(scope, started)

        val sessions = runCatching {
            sessionRepo.observeByAssistant(assistantId).firstOrNull().orEmpty()
                .sortedByDescending { it.updatedAt }
                .take(MemoryDreamBudget.MAX_CONVERSATIONS_PER_RUN)
        }.getOrElse { return@withScopeLock failedRun(scope, started, "读取会话列表失败：${it.message}") }

        val prepared = prepareRun(scope, sessions, "ASSISTANT", assistantId) { assistant.modelId }
            ?: return@withScopeLock skippedRun(scope, started)
        if (!prepared.hasPending) return@withScopeLock skippedRun(scope, started)
        val modelId = prepared.feedAssistantModelId ?: prepared.fallbackModelId
        val modelContext = resolveDreamModel(modelRepo, providerRepo, modelId)
        if (modelContext.error != null) return@withScopeLock failedRun(scope, started, modelContext.error)

        val tools = memoryAutoTools(PinnedAssistantResolver(assistantId), memoryRepo)
        agentLoop.run(
            DreamLoopRequest(
                scope = scope,
                started = started,
                fullReview = false,
                system = MemoryDreamPrompts.ASSISTANT_SYSTEM,
                userPrompt = MemoryDreamPrompts.assistantUserPrompt(prepared.listing, prepared.transcripts),
                modelContext = modelContext,
                tools = tools,
                progressMessageIds = prepared.progressMessageIds,
            ),
        )
    }

    /** 多会话喂料公共段（GLOBAL/ASSISTANT 两路共用）：批次差集 / 转录 / 清单 / 进度 id。 */
    private suspend fun prepareRun(
        scope: MemoryScope,
        sessions: List<ChatSession>,
        progressType: String,
        progressId: String,
        fallbackModel: suspend (ChatSession) -> String?,
    ): PreparedRun? {
        val consolidated = progressDao.getConsolidatedMessageIds(progressType, progressId).toSet()
        val now = System.currentTimeMillis()
        val batches = sessions.mapNotNull { session ->
            runCatching { messageRepo.getTimeline(session.id).messages }.getOrNull()
                ?.let { session to computePendingMessages(it, consolidated, now) }
        }
        return PreparedRun(
            hasPending = batches.any { it.second.isNotEmpty() },
            fallbackModelId = sessions.firstOrNull()?.let { fallbackModel(it) },
            feedAssistantModelId = batches.firstOrNull { it.second.isNotEmpty() }?.first?.modelId,
            transcripts = batches.joinToString("\n\n") { (session, messages) ->
                renderTranscript(session.id, capToTurnBudget(messages))
            },
            listing = memoryRepo.getFiles(scope)
                .joinToString("\n") { "${it.path} | ${it.title} | ${it.description}" },
            progressMessageIds = batches.flatMap { (_, messages) -> capToTurnBudget(messages).map { it.id } },
        )
    }

    private data class PreparedRun(
        val hasPending: Boolean,
        val fallbackModelId: String?,
        val feedAssistantModelId: String?,
        val transcripts: String,
        val listing: String,
        val progressMessageIds: List<String>,
    )

    // ---- 回环（本体已拆 MemoryDreamAgentLoop，守 300 硬门）----

    private fun skippedRun(scope: MemoryScope, started: Long) = MemoryDreamRun(
        scope = scope,
        finishedAt = System.currentTimeMillis(),
        fullReview = false,
        error = null,
        durationMs = System.currentTimeMillis() - started,
    )

    private fun failedRun(scope: MemoryScope, started: Long, reason: String) = MemoryDreamRun(
        scope = scope,
        finishedAt = System.currentTimeMillis(),
        fullReview = false,
        error = reason,
        durationMs = System.currentTimeMillis() - started,
    )

    private suspend fun withScopeLock(key: String, block: suspend () -> MemoryDreamRun): MemoryDreamRun {
        val mutex = synchronized(scopeLocks) { scopeLocks.getOrPut(key) { Mutex() } }
        return mutex.withLock { block() }
    }
}

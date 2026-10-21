package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.store.recordProgress
import com.mine.minechat.core.memory.tool.NoMemoryContextResolver
import com.mine.minechat.core.memory.tool.PinnedConversationResolver
import com.mine.minechat.core.memory.tool.memoryAutoTools
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 沉淀整理器（两路）：单域 Mutex 内的 mini agent 回环——
 * 纪律 prompt + 工具（自动摘 delete）→ ChatStreamRepository.stream →
 * 收 ToolCalls → 本地 invoke → role=tool 回填 → 再请求；≤32 步；成功才写进度行。
 *
 * 会话路：一个 agent 双桶落笔——本会话桶（scope="session"，随本会话存亡）+ 当前角色桶（缺省，
 * 跨对话持久）；模型按「长期 vs 本局」自己分流，两栏（画像 / 综合）由路径约定。
 * 全局路：跨会话汇总去重（≤8 会话/批）。
 * 模型 = 会话当前模型（须 TOOL 能力 + OpenAI 兼容 wire，否则跳过 + 可读原因）。
 * 沉淀消息 ephemeral 不落库；memory.db 只落进度行与产物。
 * 失败不自动重试——scheduler 的 failed 标记决定下次触发（新内容或手动）。
 */
internal class MemoryConsolidator(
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
        /** 整理步数上限。 */
        const val MAX_STEPS = 32
    }

    private val scopeLocks = mutableMapOf<String, Mutex>()
    private val agentLoop = MemoryConsolidationLoop(streamRepo, progressDao)

    /** 会话路整理：本会话 ≤12 轮 → 会话桶 + 角色桶双落笔；进度键 = SESSION:sessionId。[onProgress] = D13 进度行转发。 */
    suspend fun consolidateConversation(
        sessionId: String,
        onProgress: ((String) -> Unit)? = null,
    ): MemoryConsolidationRun = withScopeLock("SESSION:$sessionId") {
        val started = System.currentTimeMillis()
        val scope = MemoryScope.session(sessionId)
        val session = sessionRepo.getById(sessionId)
            ?: return@withScopeLock failedRun(scope, started, "会话不存在（可能已删除）。")
        val assistant = assistantRepo.getById(session.assistantId)
            ?: return@withScopeLock failedRun(scope, started, "所属助手不存在（可能已删除）。")
        if (MEMORY_TOOL_ID !in assistant.localTools) return@withScopeLock skippedRun(scope, started)

        // 喂料：12 轮 pending + 会话桶清单 + 角色桶清单（基线在，模型自行合并更新）
        val pending = runCatching {
            val timeline = messageRepo.getTimeline(sessionId)
            val consolidated = progressDao.getConsolidatedMessageIds("SESSION", sessionId).toSet()
            capToTurnBudget(computePendingMessages(timeline.messages, consolidated))
        }.getOrElse { return@withScopeLock failedRun(scope, started, "读取会话数据失败：${it.message}") }
        if (pending.isEmpty()) return@withScopeLock skippedRun(scope, started)

        val sessionListing = memoryRepo.getFiles(scope)
            .joinToString("\n") { "${it.name} | ${it.description}" }
        val assistantListing = memoryRepo.getFiles(MemoryScope.assistant(assistant.id))
            .joinToString("\n") { "${it.name} | ${it.description}" }

        val modelContext = resolveConsolidationModel(modelRepo, providerRepo, session.modelId ?: assistant.modelId)
        if (modelContext.error != null) return@withScopeLock failedRun(scope, started, modelContext.error)

        val tools = memoryAutoTools(PinnedConversationResolver(sessionId, assistant.id), memoryRepo)
        agentLoop.run(
            ConsolidationLoopRequest(
                scope = scope,
                started = started,
                fullReview = false,
                system = MemoryConsolidationPrompts.CONVERSATION_SYSTEM,
                userPrompt = MemoryConsolidationPrompts.conversationUserPrompt(
                    sessionListing,
                    assistantListing,
                    renderTranscript(sessionId, pending),
                ),
                modelContext = modelContext,
                tools = tools,
                progressMessageIds = pending.map { it.id },
                onProgress = onProgress,
            ),
        )
    }

    /** 全局路整理（勾组助手全部会话，≤8 会话/批；跨会话汇总去重）。[fullReview] = 手动「立即整理」全库检查。 */
    suspend fun consolidateGlobal(
        fullReview: Boolean,
        onProgress: ((String) -> Unit)? = null,
    ): MemoryConsolidationRun = withScopeLock("GLOBAL") {
        val started = System.currentTimeMillis()
        val scope = MemoryScope.global()
        // 喂料：勾了记忆组的助手的会话（按最后活跃倒序 ≤8）
        val sessions = runCatching {
            assistantRepo.assistantsNow()
                .filter { it.localTools.contains(MEMORY_TOOL_ID) }
                .flatMap { assistant -> sessionRepo.observeByAssistant(assistant.id).firstOrNull().orEmpty() }
                .sortedByDescending { it.updatedAt }
                .take(ConsolidationBudget.MAX_CONVERSATIONS_PER_RUN)
        }.getOrElse { return@withScopeLock failedRun(scope, started, "读取会话列表失败：${it.message}") }

        val prepared = prepareRun(scope, sessions, "GLOBAL", "") { session ->
            sessionRepo.getById(session.id)?.assistantId?.let { assistantRepo.getById(it)?.modelId }
        }
            ?: return@withScopeLock skippedRun(scope, started)
        if (!fullReview && !prepared.hasPending) return@withScopeLock skippedRun(scope, started)
        // 模型取自首个有待整理内容的会话（其当前模型），回退其助手默认模型
        val modelId = prepared.feedAssistantModelId ?: prepared.fallbackModelId
        val modelContext = resolveConsolidationModel(modelRepo, providerRepo, modelId)
        if (modelContext.error != null) return@withScopeLock failedRun(scope, started, modelContext.error)

        val tools = memoryAutoTools(NoMemoryContextResolver, memoryRepo)
        agentLoop.run(
            ConsolidationLoopRequest(
                scope = scope,
                started = started,
                fullReview = fullReview,
                system = MemoryConsolidationPrompts.GLOBAL_SYSTEM,
                userPrompt = MemoryConsolidationPrompts.globalUserPrompt(prepared.listing, prepared.transcripts, fullReview),
                modelContext = modelContext,
                tools = tools,
                progressMessageIds = prepared.progressMessageIds,
                onProgress = onProgress,
            ),
        )
    }

    /** 全局路多会话喂料公共段：批次差集 / 转录 / 清单 / 进度 id。 */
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
                .joinToString("\n") { "${it.name} | ${it.description}" },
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

    // ---- 回环（本体住 core:domain/task/agent TaskAgentRunner 底座；本包只装 Spec 与落点）----

    private fun skippedRun(scope: MemoryScope, started: Long) = MemoryConsolidationRun(
        scope = scope,
        finishedAt = System.currentTimeMillis(),
        fullReview = false,
        error = null,
        durationMs = System.currentTimeMillis() - started,
    )

    private fun failedRun(scope: MemoryScope, started: Long, reason: String) = MemoryConsolidationRun(
        scope = scope,
        finishedAt = System.currentTimeMillis(),
        fullReview = false,
        error = reason,
        durationMs = System.currentTimeMillis() - started,
    )

    private suspend fun withScopeLock(key: String, block: suspend () -> MemoryConsolidationRun): MemoryConsolidationRun {
        val mutex = synchronized(scopeLocks) { scopeLocks.getOrPut(key) { Mutex() } }
        return mutex.withLock { block() }
    }
}

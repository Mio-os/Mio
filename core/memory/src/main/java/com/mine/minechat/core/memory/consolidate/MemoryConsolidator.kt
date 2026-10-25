package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.task.agent.TaskAgentOutcome
import com.mine.minechat.core.domain.task.agent.TaskAgentRunner
import com.mine.minechat.core.domain.task.agent.TaskAgentSpec
import com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.tool.NoMemoryContextResolver
import com.mine.minechat.core.memory.tool.PinnedConversationResolver
import com.mine.minechat.core.memory.tool.memoryAutoTools
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * 沉淀整理器（两路）：单域 Mutex 内的 mini agent 回环——
 * 纪律 prompt + 工具（自动摘 delete）→ ChatStreamRepository.stream →
 * 收 ToolCalls → 本地 invoke → role=tool 回填 → 再请求；≤32 步；成功才写进度行。
 *
 * 会话路：一个 agent 双桶落笔——本会话桶（scope="session"，随本会话存亡）+ 当前角色桶（缺省，
 * 跨对话持久）；模型按「长期 vs 本局」自己分流，两栏（画像 / 综合）由路径约定。
 * 全局路：**map-reduce**（T4）——每会话提取候选（单发并行）→ 融合回环去重合并写 GLOBAL（≤8 会话/批）。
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

        /** 全局路 map 并行度（T4 单裁）：提取是单发小请求，3 路即可；reduce 单走。 */
        const val EXTRACT_CONCURRENCY = 3
    }

    private val scopeLocks = mutableMapOf<String, Mutex>()
    private val agentLoop = MemoryConsolidationLoop(streamRepo, progressDao)

    /** 全局路 map 的提取器（单发，无工具——只产候选清单，落库一律在 reduce）。 */
    private val runner = TaskAgentRunner(streamRepo)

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
        if (MEMORY_TOOL_ID !in (session.config ?: SessionConfig.of(assistant)).localTools) {
            return@withScopeLock skippedRun(scope, started)
        }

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

    /**
     * 全局路整理（勾组助手全部会话，≤8 会话/批）：**map-reduce**（T4）——
     * map = 每会话一次「候选提取」单发 Spec（无工具、只产清单不落桶，并行 ≤[EXTRACT_CONCURRENCY]）；
     * reduce = 一个带 memory 工具的融合回环，把候选去重合并写进 GLOBAL。
     * 失败语义：单会话提取失败不拖批（该批不进进度、下次重试）；有待整理内容却**全部**提取失败 → 整体失败。
     * [fullReview] = 手动「立即整理」全库检查（候选为空也跑一遍清理）。
     */
    suspend fun consolidateGlobal(
        fullReview: Boolean,
        onProgress: ((String) -> Unit)? = null,
    ): MemoryConsolidationRun = withScopeLock("GLOBAL") {
        val started = System.currentTimeMillis()
        val scope = MemoryScope.global()
        // 喂料：本会话快照勾了记忆组的会话（按最后活跃倒序 ≤8；无快照才回退助手）
        val sessions = runCatching {
            assistantRepo.assistantsNow()
                .flatMap { assistant ->
                    sessionRepo.observeByAssistant(assistant.id).firstOrNull().orEmpty()
                        .filter { MEMORY_TOOL_ID in (it.config ?: SessionConfig.of(assistant)).localTools }
                }
                .sortedByDescending { it.updatedAt }
                .take(ConsolidationBudget.MAX_CONVERSATIONS_PER_RUN)
        }.getOrElse { return@withScopeLock failedRun(scope, started, "读取会话列表失败：${it.message}") }

        val prepared = runCatching { prepareGlobal(sessions) }
            .getOrElse { return@withScopeLock failedRun(scope, started, "读取会话数据失败：${it.message}") }
        if (!fullReview && !prepared.hasPending) return@withScopeLock skippedRun(scope, started)
        // 模型取自首个有待整理内容的会话（其当前模型），回退其助手默认模型
        val modelContext = resolveConsolidationModel(modelRepo, providerRepo, prepared.modelId)
        if (modelContext.error != null) return@withScopeLock failedRun(scope, started, modelContext.error)

        // map：并行提取（仅待整理会话；单点失败不拖批——失败批不进进度，下次重试）
        val extraction = runMap(prepared.batches, modelContext)
        val anyPending = prepared.batches.any { it.pendingIds.isNotEmpty() }
        if (anyPending && extraction.succeeded == 0) {
            return@withScopeLock failedRun(scope, started, "全局候选提取全部失败：${extraction.firstError ?: "未知原因"}")
        }
        // reduce：带 memory 工具的回环，去重合并写 GLOBAL（候选为空 + fullReview 也跑一遍清理）
        val tools = memoryAutoTools(NoMemoryContextResolver, memoryRepo)
        agentLoop.run(
            ConsolidationLoopRequest(
                scope = scope,
                started = started,
                fullReview = fullReview,
                system = MemoryConsolidationPrompts.GLOBAL_SYSTEM,
                userPrompt = MemoryConsolidationPrompts.globalReducePrompt(
                    prepared.listing,
                    extraction.candidates,
                    fullReview,
                ),
                modelContext = modelContext,
                tools = tools,
                progressMessageIds = extraction.progressIds,
                onProgress = onProgress,
            ),
        )
    }

    /** 全局路喂料（map 前段）：每会话差集 + 转录 + 待整理消息 id + 模型 + GLOBAL 清单。 */
    private suspend fun prepareGlobal(sessions: List<ChatSession>): GlobalPrepared {
        val consolidated = progressDao.getConsolidatedMessageIds("GLOBAL", "").toSet()
        val now = System.currentTimeMillis()
        val batches = sessions.mapNotNull { session ->
            runCatching {
                val messages = messageRepo.getTimeline(session.id).messages
                val pending = capToTurnBudget(computePendingMessages(messages, consolidated, now))
                SessionBatch(session.id, renderTranscript(session.id, pending), pending.map { it.id })
            }.getOrNull()
        }
        val target = batches.firstOrNull { it.pendingIds.isNotEmpty() }?.let { sessionRepo.getById(it.sessionId) }
            ?: sessions.firstOrNull()
        return GlobalPrepared(
            batches = batches,
            hasPending = batches.any { it.pendingIds.isNotEmpty() },
            modelId = target?.let { session ->
                session.modelId?.takeIf { it.isNotBlank() } ?: assistantRepo.getById(session.assistantId)?.modelId
            },
            listing = memoryRepo.getFiles(MemoryScope.global())
                .joinToString("\n") { "${it.name} | ${it.description}" },
        )
    }

    private data class SessionBatch(val sessionId: String, val transcript: String, val pendingIds: List<String>)

    private data class GlobalPrepared(
        val batches: List<SessionBatch>,
        val hasPending: Boolean,
        val modelId: String?,
        val listing: String,
    )

    private data class ExtractionResult(
        val candidates: List<String>,
        val progressIds: List<String>,
        val succeeded: Int,
        val firstError: String?,
    )

    /** map 阶段：并行提取；单批失败只丢该批（不进进度 → 下次重试），全失败由调用方判整体失败。 */
    private suspend fun runMap(
        batches: List<SessionBatch>,
        modelContext: MemoryModelContext,
    ): ExtractionResult {
        val targets = batches.filter { it.pendingIds.isNotEmpty() }
        if (targets.isEmpty()) return ExtractionResult(emptyList(), emptyList(), 0, null)
        val results = coroutineScope {
            val gate = Semaphore(EXTRACT_CONCURRENCY)
            targets.map { batch ->
                async { gate.withPermit { runCatching { extractCandidates(batch, modelContext) } } }
            }.awaitAll()
        }
        val candidates = mutableListOf<String>()
        val progressIds = mutableListOf<String>()
        var succeeded = 0
        var firstError: String? = null
        targets.forEachIndexed { index, batch ->
            results[index]
                .onSuccess {
                    succeeded++
                    candidates += it
                    progressIds += batch.pendingIds
                }
                .onFailure { if (firstError == null) firstError = it.message ?: it.javaClass.simpleName }
        }
        return ExtractionResult(candidates, progressIds, succeeded, firstError)
    }

    /** 单会话候选提取（单发、无工具；失败抛可读原因）。 */
    private suspend fun extractCandidates(batch: SessionBatch, modelContext: MemoryModelContext): String {
        val outcome = runner.run(
            TaskAgentSpec(
                seed = listOf(
                    PromptMessage("system", listOf(MemoryConsolidationPrompts.EXTRACTION_SYSTEM)),
                    PromptMessage("user", listOf(MemoryConsolidationPrompts.extractionUserPrompt(batch.transcript))),
                ),
                wireModelId = modelContext.wireId,
                provider = modelContext.provider ?: error("模型上下文缺失。"),
                maxSteps = 1,
            ),
        )
        return when (outcome) {
            is TaskAgentOutcome.Success -> outcome.result.text.ifBlank { "（无）" }
            is TaskAgentOutcome.Failed -> error(outcome.reason)
            is TaskAgentOutcome.StepsExhausted -> error("候选提取未收尾。")
        }
    }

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

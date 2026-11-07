package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.ConfigRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.task.agent.TaskAgentOutcome
import com.mine.minechat.core.domain.task.agent.TaskAgentRunner
import com.mine.minechat.core.domain.task.agent.TaskAgentSpec
import com.mine.minechat.core.memory.dao.MemoryProgressDao
import com.mine.minechat.core.memory.tool.NoMemoryContextResolver
import com.mine.minechat.core.memory.tool.memoryAutoTools
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.SYSTEM_ASSISTANT_ID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// 全局路整理（map-reduce）：每会话并行提取候选 → 融合回环去重合并写 GLOBAL。
// 会话面 = 自动记忆开着的会话（三级继承解析，≤8 按活跃倒序）；模型 = 全局记忆模型 → 回退首个待整理会话的模型。
// MEMORY 会话挂系统代理名下（回传恒 null，TTL 即弃）。
internal class MemoryGlobalConsolidator(
    private val memoryRepo: MemoryRepository,
    private val progressDao: MemoryProgressDao,
    private val messageRepo: MessageRepository,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val configRepo: ConfigRepository,
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    streamRepo: ChatStreamRepository,
    private val agentLoop: MemoryConsolidationLoop,
) {
    companion object {
        // 全局路 map 并行度：提取是单发小请求，3 路即可；reduce 单走。
        const val EXTRACT_CONCURRENCY = 3
    }

    // 全局路 map 的提取器（单发，无工具——只产候选清单，落库一律在 reduce）。
    private val runner = TaskAgentRunner(streamRepo)

    suspend fun run(fullReview: Boolean, onProgress: ((String) -> Unit)?): MemoryConsolidationRun {
        val started = System.currentTimeMillis()
        val scope = MemoryScope.global()
        val global = configRepo.global()
        // 喂料：自动记忆开着的会话（按最后活跃倒序 ≤8）
        val sessions = runCatching {
            assistantRepo.assistantsNow()
                .flatMap { assistant ->
                    val assistantMemoryAuto = assistantRepo.assistantConfig(assistant.id).memoryAuto
                    sessionRepo.observeByAssistant(assistant.id).firstOrNull().orEmpty()
                        .filter { session ->
                            session.config?.memoryAuto ?: assistantMemoryAuto ?: global.memoryAuto ?: true
                        }
                }
                .sortedByDescending { it.updatedAt }
                .take(ConsolidationBudget.MAX_CONVERSATIONS_PER_RUN)
        }.getOrElse { return failedRun(scope, started, "读取会话列表失败：${it.message}") }

        val prepared = runCatching { prepareGlobal(sessions) }
            .getOrElse { return failedRun(scope, started, "读取会话数据失败：${it.message}") }
        if (!fullReview && !prepared.hasPending) return skippedRun(scope, started, "无待整理内容")
        // 模型 = 全局记忆模型（GLOBAL 行 memoryModelId）→ 回退首个待整理会话的当前模型 → 其助手默认模型
        val modelId = global.memoryModelId.ifBlank { prepared.modelId ?: "" }
        val modelContext = resolveConsolidationModel(modelRepo, providerRepo, modelId)
        if (modelContext.error != null) return failedRun(scope, started, modelContext.error)

        // map：并行提取（仅待整理会话；单点失败不拖批——失败批不进进度，下次重试）
        val extraction = runMap(prepared.batches, modelContext)
        val anyPending = prepared.batches.any { it.pendingIds.isNotEmpty() }
        if (anyPending && extraction.succeeded == 0) {
            return failedRun(scope, started, "全局候选提取全部失败：${extraction.firstError ?: "未知原因"}")
        }
        // reduce：带 memory 工具的回环，去重合并写 GLOBAL（候选为空 + fullReview 也跑一遍清理）
        val tools = memoryAutoTools(NoMemoryContextResolver, memoryRepo)
        return agentLoop.run(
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
                memorySessionId = createMemorySession(
                    sessionRepo = sessionRepo,
                    assistantId = SYSTEM_ASSISTANT_ID,
                    parentSessionId = null,
                    depth = 0,
                    modelId = modelId,
                ),
                onProgress = onProgress,
            ),
        )
    }

    // 全局路喂料（map 前段）：每会话差集 + 转录 + 待整理消息 id + 模型 + GLOBAL 清单。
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

    // map 阶段：并行提取；单批失败只丢该批（不进进度 → 下次重试），全失败由调用方判整体失败。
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

    // 单会话候选提取（单发、无工具；失败抛可读原因）。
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
}

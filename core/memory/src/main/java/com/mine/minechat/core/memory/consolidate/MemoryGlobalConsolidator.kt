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
import com.mine.minechat.core.model.MEMORY_GLOBAL_PRESET_ID
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.domain.automation.isStorySession
import com.mine.minechat.core.domain.prompt.memory.StorySceneMemory
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationTask
import kotlinx.coroutines.flow.first
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SYSTEM_ASSISTANT_ID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// 全局路整理（map-reduce，2026-11-09 派发统一）：map = 每会话并行提取候选（内部单发文本变换，
// 同压缩引擎类——无工具无会话）；reduce = 融合去重写 GLOBAL，经 MEMORY 会话走主管线
// （挂 builtin_system 名下、钉全局记忆预设、工具组默认只勾记忆组；无源会话可 fork，候选走任务消息）。
internal class MemoryGlobalConsolidator(
    private val memoryRepo: MemoryRepository,
    private val progressDao: MemoryProgressDao,
    private val messageRepo: MessageRepository,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    streamRepo: ChatStreamRepository,
    private val turnDispatcher: MemoryTurnDispatcher,
    private val automation: AutomationRepository? = null,
) {
    companion object {
        // 全局路 map 并行度：提取是单发小请求，3 路即可；reduce 单走。
        const val EXTRACT_CONCURRENCY = 3
    }

    // map 的提取器（单发，无工具——只产候选清单，落库一律在 reduce）。
    private val runner = com.mine.minechat.core.domain.task.agent.TaskAgentRunner(streamRepo)

    suspend fun run(fullReview: Boolean, taskModelId: String = "", recipe: AutomationTask? = null): MemoryConsolidationRun {
        val started = System.currentTimeMillis()
        val scope = MemoryScope.global()
        // 会话面 = 全部助手的主会话（2026-11-09 v2：三级闸门退役——启停 = 自动化任务 Switch；
        // 这里只管跑，不判该不该跑），≤8 按活跃倒序
        val sessions = runCatching {
            val rules = automation?.tasks?.first().orEmpty()
            assistantRepo.assistantsNow()
                .filterNot { it.id == com.mine.minechat.core.model.SYSTEM_ASSISTANT_ID }
                .flatMap { assistant -> sessionRepo.observeByAssistant(assistant.id).firstOrNull().orEmpty() }
                .filterNot { isStorySession(it, rules) }
                .sortedByDescending { it.updatedAt }
                .take(ConsolidationBudget.MAX_CONVERSATIONS_PER_RUN)
        }.getOrElse { return failedRun(scope, started, "读取会话列表失败：${it.message}") }

        val prepared = runCatching { prepareGlobal(sessions) }
            .getOrElse { return failedRun(scope, started, "读取会话数据失败：${it.message}") }
        if (!fullReview && !prepared.hasPending) return skippedRun(scope, started, "无待整理内容")
        // 模型 = 任务三件套绑定（2026-11-09 v2：全局配置「记忆沉淀模型」设置项退役，归宿 = 任务上绑）
        // → 回退首个待整理会话的模型 → 其助手默认模型
        val modelId = taskModelId.ifBlank { prepared.modelId ?: "" }
        val modelContext = resolveConsolidationModel(modelRepo, providerRepo, modelId)
        if (modelContext.error != null) return failedRun(scope, started, modelContext.error)

        // map：并行提取（仅待整理会话；单点失败不拖批——失败批不进进度，下次重试）
        val extraction = runMap(prepared.batches, modelContext)
        val anyPending = prepared.batches.any { it.pendingIds.isNotEmpty() }
        if (anyPending && extraction.succeeded == 0) {
            return failedRun(scope, started, "全局候选提取全部失败：${extraction.firstError ?: "未知原因"}")
        }
        // reduce：MEMORY 会话一轮主管线生成，去重合并写 GLOBAL（候选为空 + fullReview 也跑一遍清理）
        val memorySessionId = createMemorySession(
            sessionRepo = sessionRepo,
            assistantId = SYSTEM_ASSISTANT_ID,
            parentSessionId = null,
            depth = 0,
            modelId = modelId,
            config = SessionConfig(
                presetId = recipe?.presetId.orEmpty().takeUnless { it == com.mine.minechat.core.model.MEMORY_PRESET_ID }
                    .orEmpty().ifBlank { MEMORY_GLOBAL_PRESET_ID },
                localTools = recipe?.toolGroups.orEmpty().ifEmpty { listOf(MEMORY_TOOL_ID) },
            ),
        )
        return turnDispatcher.dispatch(
            scope = scope,
            started = started,
            fullReview = fullReview,
            memorySessionId = memorySessionId,
            modelId = modelId,
            task = listOf(recipe?.prompt.orEmpty(), MemoryConsolidationPrompts.globalReducePrompt(prepared.listing, extraction.candidates, fullReview))
                .filter { it.isNotBlank() }.joinToString("\n\n"),
            progressMessageIds = extraction.progressIds,
        )
    }

    // 全局路喂料（map 前段）：每会话差集 + 转录 + 待整理消息 id + 模型 + GLOBAL 清单。
    private suspend fun prepareGlobal(sessions: List<com.mine.minechat.core.model.ChatSession>): GlobalPrepared {
        val consolidated = progressDao.getConsolidatedMessageIds("GLOBAL", "").toSet()
        val now = System.currentTimeMillis()
        val batches = sessions.mapNotNull { session ->
            runCatching {
                val messages = messageRepo.getTimeline(session.id).messages
                if (messages.any { it.parts.any(StorySceneMemory::isSubmission) }) return@runCatching null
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
            com.mine.minechat.core.domain.task.agent.TaskAgentSpec(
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
            is com.mine.minechat.core.domain.task.agent.TaskAgentOutcome.Success -> outcome.result.text.ifBlank { "（无）" }
            is com.mine.minechat.core.domain.task.agent.TaskAgentOutcome.Failed -> error(outcome.reason)
            is com.mine.minechat.core.domain.task.agent.TaskAgentOutcome.StepsExhausted -> error("候选提取未收尾。")
        }
    }
}

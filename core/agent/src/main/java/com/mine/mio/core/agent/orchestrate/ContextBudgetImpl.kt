package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.chat.ChainWindow
import com.mine.mio.core.domain.lifecycle.SessionLifecycleInput
import com.mine.mio.core.domain.lifecycle.SessionLifecycleSource
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.prompt.macro.MacroContext
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.domain.session.BudgetOutcome
import com.mine.mio.core.domain.session.ContextBudget
import com.mine.mio.core.domain.task.CompactionBreaker
import com.mine.mio.core.domain.task.CompactionPrune
import com.mine.mio.core.domain.task.CompressConfig
import com.mine.mio.core.domain.task.CompressionBudget
import com.mine.mio.core.domain.task.CompressionOutcome
import com.mine.mio.core.domain.task.CompressionPlanner
import com.mine.mio.core.domain.task.Decision
import com.mine.mio.core.domain.task.FoldPlan
import com.mine.mio.core.domain.task.PreCompactionCache
import com.mine.mio.core.domain.task.SkipReason
import com.mine.mio.core.domain.task.TaskModelResolver
import com.mine.mio.core.domain.task.Trigger
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.log.MineLog
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

// 上下文压缩双线编排实现：
// 1. 预压缩（默认 50%）：回复落库后后台静默执行，划出前 (100-keep)% → 剔除/精简冗长工具输出 → 总结成 1 条摘要行
//    直接落库插在保留段前作为新锚点，并通知 UI 实时刷新；期间用户照常聊天不卡前台。
// 2. 触顶压缩（默认 75%）：发消息前若越线（如后台尚未压完/失败/单轮暴涨），占用前台 UI 显示「正在压缩上下文…」并阻塞放行；
//    若后台预压缩正在跑则直接接管等待，压完仍越线或后台失败则前台同步补压；失败即返回 Failed 由调用方报错中止。
// 3. 清理旧工具只作摘要前预处理，不再截胡摘要流程。
class ContextBudgetImpl(
    private val sessionRepo: SessionRepository,
    private val modelRepo: ModelRepository,
    private val messageRepo: MessageRepository,
    private val settingsRepo: UserProfileRepository,
    // 压缩引擎调用口：生产装配 ContextCompressor::compress；测试注入假引擎。
    private val compress: suspend (FoldPlan, MacroContext, String) -> CompressionOutcome,
    private val pipelineRegistry: TurnPipelineRegistry? = null,
    private val preCompactionCache: PreCompactionCache = PreCompactionCache(),
    // 同模型 KV 复用压缩通道（可选，失败自动回退标准文本压缩）。
    private val inlineCompress: (suspend (FoldPlan, Assistant, String, SessionConfig, String) -> CompressionOutcome)? = null,
    private val contextViewStore: com.mine.mio.core.domain.context.ContextViewStore? = null,
    // 摘要正式落库后的即时通知口（生产接 RuntimeTimeline::changed，驱动摘要卡与上下文环实时刷新）。
    private val onCompacted: ((String) -> Unit)? = null,
    // 按会话隔离的自动压缩熔断器（失败 3 次或压不动 3 次自动停手，手动 /compact 不受影响）。
    private val compactionBreaker: CompactionBreaker = CompactionBreaker(),
) : ContextBudget {

    override suspend fun fold(
        assistant: Assistant,
        sessionId: String,
        chain: List<ChatMessage>,
        trigger: Trigger,
        pendingInput: String,
        onStatus: ((String?) -> Unit)?,
    ): BudgetOutcome {
        val session = sessionRepo.getById(sessionId) ?: return BudgetOutcome.Skipped(null)
        val sessionConfig = AgentConfigResolver.forSession(session)
        val chatModelId = sessionConfig.chatModelId
        val config = buildConfig(sessionConfig, chatModelId, sessionConfig.compressTriggerPercent)
        val pinnedIds = contextViewStore?.get(sessionId)?.pinnedIds.orEmpty()

        // 自动档前置快速判定：未配/未开/未越触顶线直接跳过，绝不阻塞前台，也不打扰后台正在跑的预压缩。
        if (trigger == Trigger.Auto) {
            val budget = CompressionBudget.historyTokens(chain, pendingInput)
            val line = CompressionPlanner.rulerTokens(CompressionPlanner.effectiveWindowTokens(config.windowTokens), config.triggerPercent)
            if (config.modelId.isBlank()) return BudgetOutcome.Skipped(SkipReason.ModelNotConfigured)
            if (config.windowTokens <= 0) return BudgetOutcome.Skipped(SkipReason.WindowNotConfigured)
            if (config.triggerPercent <= 0) return BudgetOutcome.Skipped(SkipReason.AutoOff)
            if (budget <= line) return BudgetOutcome.Skipped(SkipReason.BelowThreshold)
        } else {
            if (config.modelId.isBlank()) return BudgetOutcome.Skipped(SkipReason.ModelNotConfigured)
            if (config.windowTokens <= 0) return BudgetOutcome.Skipped(SkipReason.WindowNotConfigured)
        }

        // 进入前台同步阻塞态（触顶压缩或手动压缩）
        onStatus?.invoke(FOREGROUND_COMPACTING_LABEL)
        try {
            return foldBlocking(assistant, sessionId, chain, trigger, pendingInput, sessionConfig, chatModelId, config, pinnedIds)
        } finally {
            onStatus?.invoke(null)
        }
    }

    // 后台预压缩入口（回复提交后异步调用）：
    // 先执行 L2 零成本观察遮蔽（有 ContextViewStore 且保护尾 8 条后可批量省出 ≥16K Token 时直接遮蔽，零 LLM 调用）；
    // 若无法通过零成本遮蔽降回预压线以下，再落入 L3 后台摘要并落库当新锚点。
    suspend fun tryPreCompact(assistant: Assistant, sessionId: String, chain: List<ChatMessage>): Boolean {
        if (preCompactionCache.isCircuitOpen(sessionId) || synchronized(compactionBreaker) { compactionBreaker.isPaused(sessionId) }) {
            return false
        }
        val session = sessionRepo.getById(sessionId) ?: return false
        val sessionConfig = AgentConfigResolver.forSession(session)
        val prePercent = sessionConfig.compressPrecompactPercent
        if (prePercent <= 0) return false
        val chatModelId = sessionConfig.chatModelId
        val config = buildConfig(sessionConfig, chatModelId, prePercent)
        if (config.modelId.isBlank() || config.windowTokens <= 0) return false

        val pinnedIds = contextViewStore?.get(sessionId)?.pinnedIds.orEmpty()
        val budget = CompressionBudget.historyTokens(chain, "")
        val decision = CompressionPlanner.decide(chain, config, Trigger.Auto, budget, pinnedIds)
        val plan = (decision as? Decision.Compress)?.plan ?: return false

        // L2 零成本观察遮蔽（对齐 docs/specs/agent-limits.md）：保护最近 8 条消息，仅批量遮蔽含大工具输出的早期消息。
        if (tryZeroCostObservationMasking(sessionId, chain, pinnedIds)) {
            onCompacted?.invoke(sessionId)
            return true
        }

        val flight = preCompactionCache.tryStartFlight(sessionId) ?: return false
        var outcome: BudgetOutcome = BudgetOutcome.Failed("预压缩未完成")
        return try {
            outcome = executeAndPersist(assistant, sessionId, chain, plan, sessionConfig, chatModelId)
            when (outcome) {
                is BudgetOutcome.Compressed -> {
                    preCompactionCache.recordSuccess(sessionId)
                    synchronized(compactionBreaker) { compactionBreaker.noteAutoSuccess(sessionId) }
                    true
                }
                else -> {
                    preCompactionCache.recordFailure(sessionId)
                    synchronized(compactionBreaker) { compactionBreaker.noteAutoFailure(sessionId) }
                    MineLog.w("Compaction", "后台预压缩失败：${(outcome as? BudgetOutcome.Failed)?.reason}，session=$sessionId")
                    false
                }
            }
        } catch (e: CancellationException) {
            outcome = BudgetOutcome.Failed("已取消")
            throw e
        } catch (t: Throwable) {
            preCompactionCache.recordFailure(sessionId)
            synchronized(compactionBreaker) { compactionBreaker.noteAutoFailure(sessionId) }
            outcome = BudgetOutcome.Failed(t.message ?: "预压缩失败")
            MineLog.w("Compaction", "后台预压缩异常：${t.message}，session=$sessionId")
            false
        } finally {
            preCompactionCache.finishFlight(sessionId, flight, outcome)
        }
    }

    private suspend fun tryZeroCostObservationMasking(
        sessionId: String,
        chain: List<ChatMessage>,
        pinnedIds: Set<String>,
    ): Boolean {
        val store = contextViewStore ?: return false
        val protectTail = 8
        if (chain.size <= protectTail) return false
        val view = store.get(sessionId)
        val candidates = mutableListOf<String>()
        var savedTokens = 0
        for (i in 0 until (chain.size - protectTail)) {
            val msg = chain[i]
            if (msg.id in pinnedIds || msg.id in view.hiddenIds) continue
            if (CompressionPlanner.isSummary(msg)) continue
            val toolChars = msg.parts.filterIsInstance<com.mine.mio.core.model.ChatMessagePart.Tool>()
                .sumOf { it.content.length }
            if (toolChars >= 2_000) {
                candidates += msg.id
                savedTokens += toolChars / 3
            }
        }
        if (candidates.isEmpty() || savedTokens < 16_000) return false
        store.update(sessionId) { cur ->
            cur.copy(hiddenIds = cur.hiddenIds + candidates, revision = cur.revision + 1L)
        }
        return true
    }

    private suspend fun foldBlocking(
        assistant: Assistant,
        sessionId: String,
        initialChain: List<ChatMessage>,
        trigger: Trigger,
        pendingInput: String,
        sessionConfig: SessionConfig,
        chatModelId: String,
        config: CompressConfig,
        pinnedIds: Set<String>,
    ): BudgetOutcome {
        var activeChain = initialChain
        // 若后台预压缩正在跑：直接接管等待其落库完成，再决定是否放行或补压。
        while (true) {
            val running = preCompactionCache.currentFlight(sessionId)
            if (running != null) {
                val waited = runCatching { running.await() }.getOrNull()
                val latest = messageRepo.getTimeline(sessionId).messages
                if (latest.isNotEmpty()) activeChain = latest
                if (waited is BudgetOutcome.Compressed) {
                    if (trigger == Trigger.Manual) {
                        return waited.copy(chain = if (latest.isNotEmpty()) latest else waited.chain)
                    }
                    val newBudget = CompressionBudget.historyTokens(activeChain, pendingInput)
                    val line = CompressionPlanner.rulerTokens(CompressionPlanner.effectiveWindowTokens(config.windowTokens), config.triggerPercent)
                    if (newBudget <= line) {
                        return waited.copy(chain = if (latest.isNotEmpty()) latest else waited.chain)
                    }
                }
                continue
            }

            val flight = preCompactionCache.tryStartFlight(sessionId) ?: continue
            var outcome: BudgetOutcome = BudgetOutcome.Failed("压缩未完成")
            return try {
                val budget = CompressionBudget.historyTokens(activeChain, pendingInput)
                outcome = when (val decision = CompressionPlanner.decide(activeChain, config, trigger, budget, pinnedIds)) {
                    is Decision.Skip -> BudgetOutcome.Skipped(decision.reason)
                    is Decision.Compress -> {
                        executeAndPersist(assistant, sessionId, activeChain, decision.plan, sessionConfig, chatModelId)
                            .also {
                                if (it is BudgetOutcome.Compressed) {
                                    preCompactionCache.recordSuccess(sessionId)
                                    synchronized(compactionBreaker) { compactionBreaker.clear(sessionId) }
                                }
                            }
                    }
                }
                outcome
            } catch (e: CancellationException) {
                outcome = BudgetOutcome.Failed("已取消")
                throw e
            } catch (t: Throwable) {
                outcome = BudgetOutcome.Failed(t.message ?: "压缩失败")
                outcome
            } finally {
                preCompactionCache.finishFlight(sessionId, flight, outcome)
            }
        }
    }

    private suspend fun buildConfig(
        sessionConfig: SessionConfig,
        chatModelId: String,
        triggerPercent: Int,
    ): CompressConfig = CompressConfig(
        modelId = TaskModelResolver.compressModelIdOrFallback(sessionConfig, chatModelId),
        windowTokens = TaskModelResolver.chatWindowTokens(modelRepo.getById(chatModelId)),
        triggerPercent = triggerPercent,
        keepPercent = sessionConfig.compressKeepPercent,
        ratio = sessionConfig.compressRatio,
    )

    // 一次真正的摘要压缩：只对前 (100-keep)% 待折叠区做冗余工具预处理 → 调模型摘要 → 落摘要行插新锚点 → 通知实时刷新。
    private suspend fun executeAndPersist(
        assistant: Assistant,
        sessionId: String,
        chain: List<ChatMessage>,
        plan: FoldPlan,
        sessionConfig: SessionConfig,
        chatModelId: String,
    ): BudgetOutcome {
        val preparedPlan = plan.copy(
            foldedMessages = CompactionPrune.pruneFoldedForSummary(plan.foldedMessages),
        )
        val success = when (val outcome = executeCompression(assistant, sessionId, preparedPlan, sessionConfig, chatModelId)) {
            is CompressionOutcome.Failed -> return BudgetOutcome.Failed(outcome.reason)
            is CompressionOutcome.Success -> outcome
        }
        return try {
            // 并发幂等保护：若在摘要生成期间已有更新的摘要行落在折叠尾或更后，直接复用最新链不重复插行。
            val currentBeforeInsert = messageRepo.getTimeline(sessionId).messages
            if (currentBeforeInsert.isNotEmpty()) {
                val tailIdx = currentBeforeInsert.indexOfFirst { it.id == plan.foldedToId }
                if (tailIdx < 0) return BudgetOutcome.Failed("待折叠消息已变更")
                val latestSummaryIdx = currentBeforeInsert.indexOfLast { CompressionPlanner.isSummary(it) }
                if (latestSummaryIdx >= tailIdx) {
                    val folded = plan.foldedMessages.count { !CompressionPlanner.isSummary(it) }
                    return BudgetOutcome.Compressed(chain = currentBeforeInsert, foldedCount = folded)
                }
            }
            val row = messageRepo.insertSummary(
                sessionId = sessionId,
                id = UUID.randomUUID().toString(),
                content = success.content,
                foldedFromId = plan.foldedFromId,
                foldedToId = plan.foldedToId,
                modelId = success.modelId,
            )
            onCompacted?.invoke(sessionId)
            val folded = plan.foldedMessages.count { !CompressionPlanner.isSummary(it) }
            val injectedContexts = pipelineRegistry?.sessionPipeline(sessionId, assistant.id)?.run(
                SessionLifecycleInput(
                    sessionId = sessionId,
                    assistantId = assistant.id.orEmpty(),
                    source = SessionLifecycleSource.COMPACT,
                    foldedCount = folded,
                ),
            ).orEmpty()
            val latestAfterInsert = messageRepo.getTimeline(sessionId).messages
            val nextChain = if (latestAfterInsert.any { it.id == row.id }) {
                latestAfterInsert
            } else {
                plan.applyTo(chain, row)
            }
            BudgetOutcome.Compressed(
                chain = nextChain,
                foldedCount = folded,
                injectedContexts = injectedContexts,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            BudgetOutcome.Failed(e.message)
        }
    }

    private suspend fun executeCompression(
        assistant: Assistant,
        sessionId: String,
        plan: FoldPlan,
        sessionConfig: SessionConfig,
        chatModelId: String,
    ): CompressionOutcome {
        val locale = Locale.getDefault().toLanguageTag()
        if (inlineCompress != null && plan.modelId == chatModelId) {
            val inlineRes = try {
                inlineCompress.invoke(plan, assistant, sessionId, sessionConfig, locale)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                CompressionOutcome.Failed(e.message ?: "inline-compact-error")
            }
            if (inlineRes is CompressionOutcome.Success) return inlineRes
        }
        val profile = settingsRepo.userProfile.first()
        val macro = MacroContext(user = profile.name, char = assistant.name)
        return try {
            compress(plan, macro, locale)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            CompressionOutcome.Failed(e.message ?: "压缩失败")
        }
    }

    companion object {
        const val FOREGROUND_COMPACTING_LABEL = "正在压缩上下文…"
    }
}

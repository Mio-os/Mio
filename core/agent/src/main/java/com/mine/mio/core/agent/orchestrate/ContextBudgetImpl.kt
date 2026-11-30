package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.lifecycle.SessionLifecycleInput
import com.mine.mio.core.domain.lifecycle.SessionLifecycleSource
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.prompt.macro.MacroContext
import com.mine.mio.core.domain.prompt.pipeline.PromptRouteResolver
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.session.BudgetOutcome
import com.mine.mio.core.domain.session.ContextBudget
import com.mine.mio.core.domain.task.CompressConfig
import com.mine.mio.core.domain.task.CompressionBudget
import com.mine.mio.core.domain.task.CompressionOutcome
import com.mine.mio.core.domain.task.CompressionPlanner
import com.mine.mio.core.domain.task.ContextCompressor
import com.mine.mio.core.domain.task.Decision
import com.mine.mio.core.domain.task.FoldPlan
import com.mine.mio.core.domain.task.TaskModelResolver
import com.mine.mio.core.domain.task.Trigger
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

// 上下文压缩决策实现（服务化方案 T9.2）：读会话行快照 → CompressionPlanner.decide → 引擎 → 落摘要行 → 接回缝上。
// 判定与执行自 feature:chat ChatCompressor 下沉（通知/回音留消费方——Skipped/Failed 带原因返回）；
// 引擎经注入 lambda 保可测（生产 = ContextCompressor::compress）；纯 JVM。
class ContextBudgetImpl(
    private val sessionRepo: SessionRepository,
    private val modelRepo: ModelRepository,
    private val messageRepo: MessageRepository,
    private val settingsRepo: SettingsRepository,
    // 压缩引擎调用口：生产装配 ContextCompressor::compress；测试注入假引擎。
    private val compress: suspend (FoldPlan, MacroContext, String) -> CompressionOutcome,
    private val pipelineRegistry: TurnPipelineRegistry? = null,
    private val preCompactionCache: com.mine.mio.core.domain.task.PreCompactionCache? = null,
    // 同模型 KV 缓存复用压缩通道（P2-2A）：当压缩模型与主聊天模型一致时优先复用前缀缓存，失败自动回退 compress。
    private val inlineCompress: (suspend (FoldPlan, Assistant, String, com.mine.mio.core.model.SessionConfig, String) -> CompressionOutcome)? = null,
    private val contextViewStore: com.mine.mio.core.domain.context.ContextViewStore? = null,
) : ContextBudget {

    override suspend fun fold(
        assistant: Assistant,
        sessionId: String,
        chain: List<ChatMessage>,
        trigger: Trigger,
        pendingInput: String,
    ): BudgetOutcome {
        // #47 零引用：四件全读会话快照，缺快照才回退助手一次。
        // 会话行不在 = 刚被删除（删除与发送赛跑）：静默不压，让发送链的墓碑门卫收尾。
        val session = sessionRepo.getById(sessionId) ?: return BudgetOutcome.Skipped(null)
        val sessionConfig = com.mine.mio.core.domain.session.AgentConfigResolver.forSession(session, assistant)
        // 分母的模型行走与发送链路同一个解析序（会话模型优先，见 GenerationScope.kt）；压缩无无头覆盖 ⇒ scope = null。
        val chatModelId = sessionConfig.chatModelId
        val effectiveTrigger = com.mine.mio.core.model.effectiveCompressTriggerPercent(sessionConfig.compressTriggerPercent)
        val config = CompressConfig(
            modelId = TaskModelResolver.compressModelIdOrFallback(sessionConfig, chatModelId),
            // 分母 = 聊天模型的窗口（不是压缩模型的，二者常差十倍）；未手填按默认 262000，模型行缺失 ⇒ 0 ⇒ decide 拦下
            windowTokens = TaskModelResolver.chatWindowTokens(modelRepo.getById(chatModelId)),
            triggerPercent = effectiveTrigger,
            // 保留比例的分母是**本次实际上下文**，由 decide 内部的 budgetTokens 承担
            keepPercent = sessionConfig.compressKeepPercent,
            // 原样摘来不夹范围：生效值由 CompressionPlanner.effectiveRatio 一处解析
            ratio = sessionConfig.compressRatio,
        )
        val budget = CompressionBudget.historyTokens(chain, pendingInput)
        val pinnedIds = contextViewStore?.get(sessionId)?.pinnedIds.orEmpty()
        return when (val decision = CompressionPlanner.decide(chain, config, trigger, budget, pinnedIds)) {
            is Decision.Skip -> BudgetOutcome.Skipped(decision.reason)
            is Decision.Compress -> run(assistant, sessionId, chain, decision.plan, sessionConfig, chatModelId)
        }
    }

    // 后台预压缩入口（P2-2A）：在 [triggerPercent - 12%, triggerPercent] 预热区提前算好候选摘要存盘缓存，
    // 不动 Room 消息树；真撞线时由 fold 校验指纹零等待秒切。
    suspend fun tryPreCompact(assistant: Assistant, sessionId: String, chain: List<ChatMessage>): Boolean {
        val cache = preCompactionCache ?: return false
        if (cache.isCircuitOpen(sessionId) || !cache.tryAcquireInFlight(sessionId)) return false
        try {
            val session = sessionRepo.getById(sessionId) ?: return false
            val sessionConfig = com.mine.mio.core.domain.session.AgentConfigResolver.forSession(session, assistant)
            // 仅「预压缩」方式启用后台预热；「触顶压缩」跳过后台预热、到线同步压缩。
            if (!sessionConfig.compressPrecompact) return false
            val chatModelId = sessionConfig.chatModelId
            val effectiveTrigger = com.mine.mio.core.model.effectiveCompressTriggerPercent(sessionConfig.compressTriggerPercent)
            val config = CompressConfig(
                modelId = TaskModelResolver.compressModelIdOrFallback(sessionConfig, chatModelId),
                windowTokens = TaskModelResolver.chatWindowTokens(modelRepo.getById(chatModelId)),
                triggerPercent = effectiveTrigger,
                keepPercent = sessionConfig.compressKeepPercent,
                ratio = sessionConfig.compressRatio,
            )
            if (config.modelId.isBlank() || config.windowTokens <= 0 || config.triggerPercent <= 0) return false
            val budget = CompressionBudget.historyTokens(chain, "")
            val triggerLine = CompressionPlanner.rulerTokens(config.windowTokens, config.triggerPercent)
            val prePercent = (config.triggerPercent - PRECOMPACT_LEAD_PERCENT).coerceAtLeast(1)
            val preLine = CompressionPlanner.rulerTokens(config.windowTokens, prePercent)
            if (budget <= preLine || budget > triggerLine) return false
            val pinnedIds = contextViewStore?.get(sessionId)?.pinnedIds.orEmpty()
            val decision = CompressionPlanner.decide(chain, config, Trigger.Manual, budget, pinnedIds)
            val plan = (decision as? Decision.Compress)?.plan ?: return false
            val existing = cache.peek(sessionId)
            if (existing != null &&
                existing.foldedFromId == plan.foldedFromId &&
                existing.foldedToId == plan.foldedToId &&
                existing.modelId == plan.modelId
            ) return true
            val outcome = executeCompression(assistant, sessionId, plan, sessionConfig, chatModelId)
            return when (outcome) {
                is CompressionOutcome.Success -> {
                    cache.put(
                        sessionId,
                        com.mine.mio.core.domain.task.PreCompactionDraft(
                            foldedFromId = plan.foldedFromId,
                            foldedToId = plan.foldedToId,
                            modelId = outcome.modelId,
                            content = outcome.content,
                            chunkCount = outcome.chunkCount,
                        ),
                    )
                    true
                }
                is CompressionOutcome.Failed -> {
                    cache.recordFailure(sessionId)
                    false
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            cache.recordFailure(sessionId)
            return false
        } finally {
            cache.releaseInFlight(sessionId)
        }
    }

    // 一次真压缩：优先命中后台预压缩草稿（零等待）→ 同模型 KV 复用压缩 → 原文本摘要通道 → 落摘要行接缝。
    private suspend fun run(
        assistant: Assistant,
        sessionId: String,
        chain: List<ChatMessage>,
        plan: FoldPlan,
        sessionConfig: com.mine.mio.core.model.SessionConfig,
        chatModelId: String,
    ): BudgetOutcome {
        val cached = preCompactionCache?.consumeMatching(sessionId, plan.foldedFromId, plan.foldedToId, plan.modelId)
        val success = if (cached != null) {
            CompressionOutcome.Success(cached.content, cached.modelId, cached.chunkCount)
        } else {
            when (val outcome = executeCompression(assistant, sessionId, plan, sessionConfig, chatModelId)) {
                is CompressionOutcome.Failed -> return BudgetOutcome.Failed(outcome.reason)
                is CompressionOutcome.Success -> outcome
            }
        }
        return try {
            val row = messageRepo.insertSummary(
                sessionId = sessionId,
                id = UUID.randomUUID().toString(),
                content = success.content,
                foldedFromId = plan.foldedFromId,
                foldedToId = plan.foldedToId,
                modelId = success.modelId,
            )
            preCompactionCache?.clearSession(sessionId)
            val folded = plan.foldedMessages.count { !CompressionPlanner.isSummary(it) }
            val injectedContexts = pipelineRegistry?.sessionPipeline(sessionId, assistant.id)?.run(
                SessionLifecycleInput(
                    sessionId = sessionId,
                    assistantId = assistant.id.orEmpty(),
                    source = SessionLifecycleSource.COMPACT,
                    foldedCount = folded,
                ),
            ).orEmpty()
            BudgetOutcome.Compressed(
                chain = plan.applyTo(chain, row),
                foldedCount = folded,
                injectedContexts = injectedContexts,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 落库门卫 / 接缝不匹配：链在判定与落库之间被改过 ⇒ 本轮不压，绝不半途改 prompt
            BudgetOutcome.Failed(e.message)
        }
    }

    private suspend fun executeCompression(
        assistant: Assistant,
        sessionId: String,
        plan: FoldPlan,
        sessionConfig: com.mine.mio.core.model.SessionConfig,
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
        const val PRECOMPACT_LEAD_PERCENT = 12
    }
}

package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.agent.runtime.resolveModelId
import com.mine.minechat.core.domain.prompt.macro.MacroContext
import com.mine.minechat.core.domain.prompt.pipeline.PromptRouteResolver
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.session.BudgetOutcome
import com.mine.minechat.core.domain.session.ContextBudget
import com.mine.minechat.core.domain.task.CompressConfig
import com.mine.minechat.core.domain.task.CompressionBudget
import com.mine.minechat.core.domain.task.CompressionOutcome
import com.mine.minechat.core.domain.task.CompressionPlanner
import com.mine.minechat.core.domain.task.ContextCompressor
import com.mine.minechat.core.domain.task.Decision
import com.mine.minechat.core.domain.task.FoldPlan
import com.mine.minechat.core.domain.task.TaskModelResolver
import com.mine.minechat.core.domain.task.Trigger
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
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
        val sessionConfig = PromptRouteResolver.effectiveConfig(session.config, assistant)
        // 分母的模型行走与发送链路同一个解析序（会话模型优先，见 GenerationScope.kt）；压缩无无头覆盖 ⇒ scope = null。
        val chatModelId = resolveModelId(scope = null, sessionModelId = session.modelId, assistant = assistant)
        val config = CompressConfig(
            modelId = TaskModelResolver.compressModelId(sessionConfig),
            // 分母 = 聊天模型的窗口（不是压缩模型的，二者常差十倍）；未手填按默认 262000，模型行缺失 ⇒ 0 ⇒ decide 拦下
            windowTokens = TaskModelResolver.chatWindowTokens(modelRepo.getById(chatModelId)),
            triggerPercent = sessionConfig.compressTriggerPercent,
            // 保留比例的分母是**本次实际上下文**，由 decide 内部的 budgetTokens 承担
            keepPercent = sessionConfig.compressKeepPercent,
            // 原样摘来不夹范围：生效值由 CompressionPlanner.effectiveRatio 一处解析
            ratio = sessionConfig.compressRatio,
        )
        val budget = CompressionBudget.historyTokens(chain, pendingInput)
        return when (val decision = CompressionPlanner.decide(chain, config, trigger, budget)) {
            is Decision.Skip -> BudgetOutcome.Skipped(decision.reason)
            is Decision.Compress -> run(assistant, sessionId, chain, decision.plan)
        }
    }

    // 一次真压缩：引擎 → 落摘要行 → 内存里把摘要接回缝上（顺序即契约）；失败即整体失败，无半截文本。
    private suspend fun run(assistant: Assistant, sessionId: String, chain: List<ChatMessage>, plan: FoldPlan): BudgetOutcome {
        val profile = settingsRepo.userProfile.first()
        val macro = MacroContext(user = profile.name, char = assistant.name)
        val outcome = try {
            compress(plan, macro, Locale.getDefault().toLanguageTag())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return BudgetOutcome.Failed(e.message)
        }
        val success = when (outcome) {
            is CompressionOutcome.Failed -> return BudgetOutcome.Failed(outcome.reason)
            is CompressionOutcome.Success -> outcome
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
            BudgetOutcome.Compressed(
                chain = plan.applyTo(chain, row),
                foldedCount = plan.foldedMessages.count { !CompressionPlanner.isSummary(it) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 落库门卫 / 接缝不匹配：链在判定与落库之间被改过 ⇒ 本轮不压，绝不半途改 prompt
            BudgetOutcome.Failed(e.message)
        }
    }
}

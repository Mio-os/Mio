package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.harness.ServiceKey
import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.domain.toolloop.ToolLoopBudget
import com.mine.mio.core.domain.toolloop.ToolLoopCompactor
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.TokenUsage

// 步间/换模压缩策略配置：支持按宿主或测试开关单独启停换模预压缩与轮间压缩。
data class StepCompactionConfig(
    val enabledOnModelSwitch: Boolean = true,
    val enabledBetweenSteps: Boolean = true,
)

// 单次压缩决策上下文：打包当步模型、窗口、用量与工具定义，由策略实现统一消费。
data class StepCompactionInput(
    val step: Int,
    val messages: List<PromptMessage>,
    val turn: ResolvedTurn,
    val assistant: Assistant,
    val sessionId: String = "",
    val lastUsage: TokenUsage? = null,
    val newResultChars: Int = 0,
    val additionalCompactInstruction: String? = null,
    val skipLlmCompact: Boolean = false,
    val onCompactError: (suspend (String) -> Unit)? = null,
)

// 步级压缩可插拔策略端口：收口 ChatAgentPorts 内原本重复硬编的「换模预压缩」与「轮间压缩」两处逻辑。
interface StepCompactionPolicy {
    suspend fun compactOnModelSwitch(input: StepCompactionInput): List<PromptMessage> = input.messages
    suspend fun compactBeforeNextStep(input: StepCompactionInput): List<PromptMessage> = input.messages

    object Noop : StepCompactionPolicy

    companion object {
        val SERVICE_KEY: ServiceKey<StepCompactionPolicy> = ServiceKey("agent.step_compaction_policy")
    }
}

// 默认基于 ToolLoopCompactor 的步级压缩实现：语义与既有 ToolLoopBudget 阈值完全一致。
class ToolLoopCompactionPolicy(
    private val compactor: ToolLoopCompactor,
    private val config: StepCompactionConfig = StepCompactionConfig(),
) : StepCompactionPolicy {

    override suspend fun compactOnModelSwitch(input: StepCompactionInput): List<PromptMessage> {
        val sessionSnapshot = AgentConfigResolver.sessionSnapshot(input.turn.sessionConfig)
        val triggerPercent = sessionSnapshot.compressTriggerPercent
        if (!config.enabledOnModelSwitch || input.turn.windowTokens <= 0 || triggerPercent <= 0) return input.messages
        val est = ToolLoopBudget.estimateFallback(input.messages, input.turn.toolDefsChars)
        if (est < ToolLoopBudget.triggerLine(input.turn.windowTokens, triggerPercent)) return input.messages
        return compactor.shrinkIfNeeded(
            messages = input.messages.toMutableList(),
            lastUsage = null,
            newResultChars = 0,
            toolDefsChars = input.turn.toolDefsChars,
            windowTokens = input.turn.windowTokens,
            assistant = input.assistant,
            sessionConfig = sessionSnapshot,
            chatModelId = input.turn.model.id,
            round = input.step,
            toolDefinitions = input.turn.toolDefinitions,
            onCompactError = input.onCompactError,
            sessionId = input.sessionId,
        )
    }

    override suspend fun compactBeforeNextStep(input: StepCompactionInput): List<PromptMessage> {
        if (!config.enabledBetweenSteps) return input.messages
        return compactor.shrinkIfNeeded(
            messages = input.messages.toMutableList(),
            lastUsage = input.lastUsage,
            newResultChars = input.newResultChars,
            toolDefsChars = input.turn.toolDefsChars,
            windowTokens = input.turn.windowTokens,
            assistant = input.assistant,
            sessionConfig = AgentConfigResolver.sessionSnapshot(input.turn.sessionConfig),
            chatModelId = input.turn.model.id,
            round = input.step,
            toolDefinitions = input.turn.toolDefinitions,
            additionalCompactInstruction = input.additionalCompactInstruction,
            skipLlmCompact = input.skipLlmCompact,
            onCompactError = input.onCompactError,
            sessionId = input.sessionId,
        )
    }
}

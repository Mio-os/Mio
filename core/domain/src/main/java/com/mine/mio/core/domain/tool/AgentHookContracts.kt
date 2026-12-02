package com.mine.mio.core.domain.tool

import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.SessionPermission
import kotlinx.serialization.json.JsonObject

sealed class PreStepDecision {
    object Allow : PreStepDecision()
    data class Reject(val reason: String) : PreStepDecision()
    // 放行并修改本步消息（rewrittenMessages 优先于 appendedMessages）。
    data class Continue(
        val appendedMessages: List<PromptMessage> = emptyList(),
        val rewrittenMessages: List<PromptMessage>? = null,
    ) : PreStepDecision()
}

data class PreStepOutcome(
    val messages: List<PromptMessage>,
    val rejectedReason: String? = null,
    val rewritten: Boolean = false,
)

sealed class RequestDecision {
    object Allow : RequestDecision()
    data class Block(val reason: String) : RequestDecision()
    data class Modify(
        val modelId: String? = null,
        val temperature: Float? = null,
        val maxTokens: Int? = null,
        val extraBodyPatch: JsonObject? = null,
        val extraHeaders: Map<String, String> = emptyMap(),
    ) : RequestDecision()
}

sealed interface RequestErrorDecision {
    data object Propagate : RequestErrorDecision
    data class Retry(
        val delayMs: Long = 0L,
        val reason: String? = null,
        val rewrittenMessages: List<PromptMessage>? = null,
        val fallbackModelId: String? = null,
        val consumeTransientAttempt: Boolean = true,
    ) : RequestErrorDecision
}

sealed interface CompactBeforeDecision {
    data object Allow : CompactBeforeDecision
    data object Skip : CompactBeforeDecision
    data class Modify(val additionalInstruction: String) : CompactBeforeDecision
}

data class CompactBeforeOutcome(
    val skipLlmCompact: Boolean = false,
    val additionalInstruction: String? = null,
)

data class TurnStoppingContext(
    val sessionId: String,
    val step: Int,
    val continuationCount: Int,
    val lastAssistantText: String,
    val toolCallCount: Int,
    val assistantId: String? = null,
    val runId: String? = null,
)

sealed interface TurnStoppingDecision {
    data object AllowStop : TurnStoppingDecision
    data class Continue(
        val injectedMessage: PromptMessage,
        val reason: String? = null,
    ) : TurnStoppingDecision
}

sealed class ToolGateDecision {
    object Allow : ToolGateDecision()
    data class Deny(val reason: String) : ToolGateDecision()
    // 改写工具入参或附加提醒；allow = true 时同时视为显式放行审批。
    data class Modify(
        val updatedArguments: JsonObject? = null,
        val additionalContexts: List<String> = emptyList(),
        val allow: Boolean = false,
    ) : ToolGateDecision()
}

data class ToolPreExecuteOutcome(
    val arguments: JsonObject,
    val deniedReason: String? = null,
    val explicitAllow: Boolean = false,
    val additionalContexts: List<String> = emptyList(),
)

// 请求前置钩子汇聚产物（P2-1A）：支持阻断或链式改写当步模型/采样参数/附加请求体/自定义头。
data class RequestGateOutcome(
    val blockedReason: String? = null,
    val modelIdOverride: String? = null,
    val temperatureOverride: Float? = null,
    val maxTokensOverride: Int? = null,
    val extraBodyPatch: JsonObject? = null,
    val extraHeaders: Map<String, String> = emptyMap(),
) {
    val hasModifications: Boolean
        get() = modelIdOverride != null || temperatureOverride != null || maxTokensOverride != null ||
            extraBodyPatch != null || extraHeaders.isNotEmpty()
}

// 请求异常恢复上下文（P2-1A）：向 request.error 钩子提供完整上下文以支持改写消息重试或切换备用模型。
data class RequestErrorContext(
    val step: Int,
    val modelId: String?,
    val error: Throwable,
    val attempt: Int,
    val sawContent: Boolean,
    val messages: List<PromptMessage> = emptyList(),
    val keepTailMessages: Int = 0,
    val sessionId: String? = null,
    val assistantId: String? = null,
    val runId: String? = null,
)

// 步后钩子裁决（工具回填后、下一步请求前）：可用于轮间瘦身、压缩或清理。
sealed interface PostStepDecision {
    data object Keep : PostStepDecision
    data class Rewrite(val messages: List<PromptMessage>) : PostStepDecision
}

data class PostStepOutcome(
    val messages: List<PromptMessage>,
    val rewritten: Boolean = false,
)

// 工具审批前置钩子上下文与裁决（强约束：不可绕过 ALWAYS_ASK 与 DENY 硬阶）。
data class PermissionRequestContext(
    val call: ToolCallContext,
    val mode: SessionPermission,
    val riskWarning: String? = null,
)

sealed interface PermissionHookDecision {
    data object Pass : PermissionHookDecision
    data object Allow : PermissionHookDecision
    data class Deny(val reason: String) : PermissionHookDecision
}

// 单次模型请求正常返回后的观测上下文（P2-5：对齐 Pi after_provider_response；用于成本计量/遥测/熔断）。
data class RequestAfterContext(
    val step: Int,
    val modelId: String?,
    val textLength: Int,
    val toolCallCount: Int,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = 0,
    val durationMs: Long = 0L,
    val sessionId: String? = null,
    val assistantId: String? = null,
    val runId: String? = null,
)

// 上下文压缩失败时的观测上下文（P2-5：对齐 Pi session_compact_failed / DsHerness summary-error）。
data class CompactErrorContext(
    val step: Int,
    val messageCount: Int,
    val error: String,
    val sessionId: String? = null,
    val assistantId: String? = null,
    val runId: String? = null,
)

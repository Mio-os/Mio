package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.task.CompressionBudget
import com.mine.mio.core.domain.task.TaskModelResolver
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ReplyContextBudget
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolDefinition

// 单轮生成上下文辅助集合：当前段身份、作用域覆盖、逐请求解析产物与回复预算追踪器。

// 一次生成内的当前段身份。仅由安全步边界更新，声明、派发与落库共用它。
class GenerationIdentity(initial: TurnIdentity) {
    var current: TurnIdentity = initial
        private set

    fun move(next: TurnIdentity) {
        current = next.copy(workspace = current.workspace, workspaceConfig = current.workspaceConfig)
    }
}

// 无头生成的作用域覆盖：主聊天传 null（沿用原口径）；子代理传自己的会话 id / 模型 / 工具组，
// 复用同一个生成适配器而不污染当前选中会话。字段 nullable = 不覆盖。
data class GenerationScope(
    val sessionId: String? = null,
    val modelId: String? = null,
    val localTools: List<String>? = null,
)

// 本地工具组解析优先级：无头 scope > 会话/全局配置。
fun resolveLocalTools(
    scope: GenerationScope?,
    sessionConfig: SessionConfig?,
): List<String> = scope?.localTools ?: sessionConfig?.localTools.orEmpty()

// 模型解析序：无头覆盖 > 会话 session.model_id > 配置 chatModelId。
fun resolveModelId(
    scope: GenerationScope?,
    sessionModelId: String?,
    sessionConfig: SessionConfig? = null,
): String = (scope?.modelId ?: sessionModelId).orEmpty()
    .ifBlank { sessionConfig?.chatModelId.orEmpty() }

// 逐请求解析产物：模型 + 服务商 + 会话配置 + 工具表 + 窗口预算（一并派生，不冻结）。
data class ResolvedTurn(
    val model: ModelInfo,
    val provider: Provider,
    val sessionConfig: SessionConfig?,
    val toolDefinitions: List<ToolDefinition>,
    val comfyOffers: Map<String, com.mine.mio.core.comfy.ComfyOffer> = emptyMap(),
) {
    val windowTokens: Int = TaskModelResolver.chatWindowTokens(model)

    // 工具定义字符量（轮间预算分量）。
    val toolDefsChars: Int
        get() = toolDefinitions.sumOf { it.name.length + it.description.length + it.inputSchema.toString().length }
}

/** 只用已报告 usage 的真实请求推进覆盖位置；后续取消不会把旧结果误标为已消费。 */
internal class ReplyBudgetTracker {
    private var checkpoint: ReplyContextBudget? = null
    private var rewritten = false

    fun record(before: Int, parts: List<ChatMessagePart>, usage: TokenUsage?) {
        if (rewritten || usage == null || usage.promptTokens <= 0) return
        val covered = CompressionBudget.replayTokens(parts)
        checkpoint = ReplyContextBudget(
            usage.promptTokens,
            usage.completionTokens.takeIf { it > 0 } ?: (covered - before).coerceAtLeast(0),
            covered,
        )
    }

    // 轮内压缩只改请求，不改落库回复。保留之前的完整回放锚点，不能用压短后的 usage 覆盖它。
    fun onHistoryRewritten() { rewritten = true }

    fun snapshot(stats: GenerationStats): GenerationStats = stats.copy(contextBudget = checkpoint)

    fun reset() { checkpoint = null; rewritten = false }
}

package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.SessionConfig

// 无头生成的作用域覆盖：主聊天传 null（沿用原口径）；子代理传自己的会话 id / 模型 / 工具组，
// 复用同一个生成适配器而不污染当前选中会话。字段 nullable = 不覆盖。
data class GenerationScope(
    val sessionId: String? = null,
    val modelId: String? = null,
    val localTools: List<String>? = null,
)

// 本地工具组解析优先级：无头 scope > 会话 config 快照 > 助手当前值。
fun resolveLocalTools(
    scope: GenerationScope?,
    sessionConfig: SessionConfig?,
    assistant: Assistant,
): List<String> = scope?.localTools ?: sessionConfig?.localTools ?: assistant.localTools

// 采样垫底：快照在场 = 快照说了算（null 也是显式值，不回退助手）；缺快照才整包回退助手一次。
fun resolveSampling(sessionConfig: SessionConfig?, assistant: Assistant): SessionConfig =
    sessionConfig ?: SessionConfig.of(assistant)

// 模型解析序：无头覆盖 > 会话 session.model_id > 助手出厂值。
fun resolveModelId(
    scope: GenerationScope?,
    sessionModelId: String?,
    assistant: Assistant,
): String = (scope?.modelId ?: sessionModelId).orEmpty()
    .ifBlank { assistant.modelId }

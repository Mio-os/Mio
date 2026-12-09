package com.mine.mio.core.agent.runtime

import com.mine.mio.core.model.SessionConfig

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

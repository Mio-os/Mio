package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig

/**
 * 无头生成的作用域覆盖（2026-10-25 子代理真会话化 A）：
 * 主聊天传 null（会话 id 读 `ChatSelection`；工具读会话 config 快照，缺失才回退助手当前值）；子代理传自己的会话 id / 模型 / 会话配置，
 * 从而复用同一个 [ChatGenerationRunner] 而不污染当前选中会话。
 *
 * 字段 nullable = 「不覆盖，沿用主聊天原口径」；子代理侧由会话快照显式填满。
 */
internal data class GenerationScope(
    val sessionId: String? = null,
    val modelId: String? = null,
    val localTools: List<String>? = null,
    val enabledMcpTools: List<String>? = null,
    val thinking: Map<ProviderType, ThinkingConfig>? = null,
)

/**
 * 工具组解析优先级：无头 scope > 会话 config 快照 > 助手当前值。
 * 主聊天 scope=null，必须读会话快照（#47 会话级开关），否则会话工具页的勾选不会进请求。
 */
internal fun resolveLocalTools(
    scope: GenerationScope?,
    sessionConfig: SessionConfig?,
    assistant: Assistant,
): List<String> = scope?.localTools ?: sessionConfig?.localTools ?: assistant.localTools

/** MCP 工具组解析口径同 [resolveLocalTools]。 */
internal fun resolveMcpTools(
    scope: GenerationScope?,
    sessionConfig: SessionConfig?,
    assistant: Assistant,
): List<String> = scope?.enabledMcpTools ?: sessionConfig?.enabledMcpTools ?: assistant.enabledMcpTools

/** 思考档位同口径：无头 scope > 会话快照 > 助手当前值（空 Map = 会话显式关闭）。 */
internal fun resolveThinking(
    scope: GenerationScope?,
    sessionConfig: SessionConfig?,
    assistant: Assistant,
): Map<ProviderType, ThinkingConfig> = scope?.thinking ?: sessionConfig?.thinking ?: assistant.thinking
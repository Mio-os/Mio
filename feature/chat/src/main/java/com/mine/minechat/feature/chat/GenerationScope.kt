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

/**
 * 采样垫底那份（2026-10-26 采样进会话私有配置层）：快照在场 = **快照说了算**——`temperature`/`topP`
 * 为 `null` 也照用（那是「关闭 = 不进请求体」的显式值，不许回退助手）；缺快照（新聊天未落库 /
 * config 坏 JSON 哨兵）才整包回退助手一次，与 `PromptRouteResolver.effectiveConfig` 同口径。
 * 预设自带采样仍优先（ST 语义不变），本函数只提供「预设没给时的那一层」。
 */
internal fun resolveSampling(sessionConfig: SessionConfig?, assistant: Assistant): SessionConfig =
    sessionConfig ?: SessionConfig.of(assistant)

/**
 * 模型解析序（2026-10-26 用户拍板「session model ID 也做到会话级别」）：
 * **无头覆盖（子代理显式传）> 会话自己的 `session.model_id` > 全局选中态 > 助手出厂值**。
 * 会话级排在选中态之前 = 生成读的是「这条会话的模型」，切会话/跨会话并发不会被别人的选中态串改；
 * 选中态退回「显示与协议解析用的当前值」，真相源是会话行（子代理与主会话同一机制）。
 */
internal fun resolveModelId(
    scope: GenerationScope?,
    sessionModelId: String?,
    selectedModelId: String,
    assistant: Assistant,
): String = (scope?.modelId ?: sessionModelId).orEmpty()
    .ifBlank { selectedModelId }
    .ifBlank { assistant.modelId }
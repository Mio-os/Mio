package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.SessionConfig

/**
 * 无头生成的作用域覆盖：
 * 主聊天传 null（会话 id 读 `ChatSelection`；工具读会话 config 快照，缺失才回退助手当前值）；子代理传自己的会话 id / 模型 / 工具组，从而复用同一个生成适配器而不污染当前选中会话。
 *
 * 字段 nullable = 「不覆盖，沿用主聊天原口径」。
 * #67 终版：**只承载本地工具组**（[localTools] = 常驻组勾选——勾 = 进上下文，不勾 = 沉池子靠 search_tools 揭示）；
 * MCP 不再按助手/会话解析（准入 = server.enabled 全局开关，故无 enabledMcpTools 字段）。
 */
data class GenerationScope(
    val sessionId: String? = null,
    val modelId: String? = null,
    val localTools: List<String>? = null,
)

/**
 * 本地工具组（常驻）解析优先级：无头 scope > 会话 config 快照 > 助手当前值（#67：勾选语义 = 常驻）。
 * 主聊天 scope=null，必须读会话快照（#47 会话级开关），否则会话工具页的勾选不会进请求。
 */
fun resolveLocalTools(
    scope: GenerationScope?,
    sessionConfig: SessionConfig?,
    assistant: Assistant,
): List<String> = scope?.localTools ?: sessionConfig?.localTools ?: assistant.localTools

/**
 * 采样垫底那份：快照在场 = **快照说了算**——`temperature`/`topP`
 * 为 `null` 也照用（那是「关闭 = 不进请求体」的显式值，不许回退助手）；缺快照（新聊天未落库 /
 * config 坏 JSON 哨兵）才整包回退助手一次，与 `PromptRouteResolver.effectiveConfig` 同口径。
 * 预设自带采样仍优先（ST 语义不变），本函数只提供「预设没给时的那一层」。
 */
fun resolveSampling(sessionConfig: SessionConfig?, assistant: Assistant): SessionConfig =
    sessionConfig ?: SessionConfig.of(assistant)

/**
 * 模型解析序（P8 订阅化，2026-11-02 用户拍板）：
 * **无头覆盖（子代理显式传）> 会话自己的 `session.model_id` > 助手出厂值**。
 * session.modelId = 唯一真相——UI 只显示它、请求只读它；UI 选中态（ChatSelection）退役出生成链，
 * 两条路径（UI/ADB/程序化）天然一致，内核零 UI 依赖。
 */
fun resolveModelId(
    scope: GenerationScope?,
    sessionModelId: String?,
    assistant: Assistant,
): String = (scope?.modelId ?: sessionModelId).orEmpty()
    .ifBlank { assistant.modelId }

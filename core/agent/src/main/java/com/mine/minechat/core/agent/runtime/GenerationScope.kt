package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.SessionConfig

/**
 * 无头生成的作用域覆盖（#67 修订版）：
 * 主聊天传 null；子代理传自己的会话 id / 模型 / 排除集，从而复用同一个生成适配器而不污染当前选中会话。
 *
 * 字段 nullable = 「不覆盖，沿用主聊天原口径」。
 * **工具勾选已从 scope 退役**（#67：准入/常驻均为全局开关，不再按助手/会话解析）；
 * [excludedTools] 是唯一的工具面覆盖——本次运行从**常驻集**里摘掉这些工具名
 * （现用例 = 子代理恒摘 `agent_run`：深度到顶不允许再派孙代）。
 */
data class GenerationScope(
    val sessionId: String? = null,
    val modelId: String? = null,
    val excludedTools: Set<String>? = null,
)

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

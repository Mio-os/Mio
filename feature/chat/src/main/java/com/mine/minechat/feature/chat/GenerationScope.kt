package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ThinkingConfig

/**
 * 无头生成的作用域覆盖（2026-10-25 子代理真会话化 A）：
 * 主聊天传 null（仍读 `ChatSelection` + 助手当前值）；子代理传自己的会话 id / 模型 / 会话配置，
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
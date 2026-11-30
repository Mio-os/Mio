package com.mine.mio.core.domain.task

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.DEFAULT_CONTEXT_TOKENS
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.SessionConfig

// 非聊天任务（压缩等）的模型解析口：会话/助手覆盖 → 全局默认 → 未配置（""）。
// 调用点一律经本对象取模型；"" = 未配置，压缩整体不可用，不回落聊天模型。
object TaskModelResolver {

    // 上下文压缩用哪个模型；"" = 未配置。
    fun compressModelId(assistant: Assistant, globalDefault: String = ""): String =
        assistant.compressModelId.ifBlank { globalDefault }

    // 会话快照口径：运行中的压缩只认会话 config，"" = 未配置，不回退助手。
    fun compressModelId(config: SessionConfig, globalDefault: String = ""): String =
        config.compressModelId.ifBlank { globalDefault }

    // 统一压缩模型解析（P2-2A）：显式配置优先，留空自动回落当前聊天模型（与轮间压缩及 DSH/ZCode/Pi 一致）。
    fun compressModelIdOrFallback(config: SessionConfig, fallbackChatModelId: String): String =
        config.compressModelId.ifBlank { fallbackChatModelId }

    // 压缩尺子分母 = 聊天模型的上下文窗口：手填正数用用户值，未填用默认，查不到模型 = 0（不可用）。
    fun chatWindowTokens(model: ModelInfo?): Int {
        if (model == null) return 0
        return model.contextTokens.takeIf { it > 0 } ?: DEFAULT_CONTEXT_TOKENS
    }
}
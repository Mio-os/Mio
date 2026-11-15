package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ToolDefinition

// 逐请求解析产物：模型 + 服务商 + 会话配置 + 工具表 + 窗口预算（一并派生，不冻结）。
data class ResolvedTurn(
    val model: ModelInfo,
    val provider: Provider,
    val sessionConfig: SessionConfig?,
    val toolDefinitions: List<ToolDefinition>,
    val nativeWebSearch: com.mine.minechat.core.model.NativeWebSearch? = null,
) {
    val windowTokens: Int = com.mine.minechat.core.domain.task.TaskModelResolver.chatWindowTokens(model)

    // 工具定义字符量（轮间预算分量）。
    val toolDefsChars: Int
        get() = toolDefinitions.sumOf { it.name.length + it.description.length + it.inputSchema.toString().length }
}

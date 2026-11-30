package com.mine.mio.core.agent.runtime

import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ToolDefinition

// 逐请求解析产物：模型 + 服务商 + 会话配置 + 工具表 + 窗口预算（一并派生，不冻结）。
data class ResolvedTurn(
    val model: ModelInfo,
    val provider: Provider,
    val sessionConfig: SessionConfig?,
    val toolDefinitions: List<ToolDefinition>,
    val comfyOffers: Map<String, com.mine.mio.core.comfy.ComfyOffer> = emptyMap(),
) {
    val windowTokens: Int = com.mine.mio.core.domain.task.TaskModelResolver.chatWindowTokens(model)

    // 工具定义字符量（轮间预算分量）。
    val toolDefsChars: Int
        get() = toolDefinitions.sumOf { it.name.length + it.description.length + it.inputSchema.toString().length }
}

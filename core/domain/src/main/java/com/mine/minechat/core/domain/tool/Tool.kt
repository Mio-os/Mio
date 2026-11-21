package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import kotlinx.serialization.json.JsonObject

// 一个可执行工具（本地或 MCP 统一抽象）：声明 + 执行，差异只在 invoke 落点。
interface Tool {
    val definition: ToolDefinition

    suspend fun definitionFor(config: com.mine.minechat.core.model.SessionConfig?): ToolDefinition = definition

    suspend fun isAvailable(): Boolean = true

    // call = 本次调用的完整身份（会话/锚/唤醒源随实参下传）；工具体只认 call，不读协程环境。
    suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent

    // 审批卡上展示的人读原文（默认 = 工具名 + 入参 JSON）；危险工具可覆写为命令原文。
    fun approvalDisplay(arguments: JsonObject): String = "${
        definition.name
    } ${arguments}"
}
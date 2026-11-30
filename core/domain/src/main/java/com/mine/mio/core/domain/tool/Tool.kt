package com.mine.mio.core.domain.tool

import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import kotlinx.serialization.json.JsonObject

// 一个可执行工具（本地或 MCP 统一抽象）：声明 + 执行，差异只在 invoke 落点。
interface Tool {
    val definition: ToolDefinition

    suspend fun definitionFor(config: com.mine.mio.core.model.SessionConfig?): ToolDefinition = definition

    suspend fun isAvailable(): Boolean = true

    // 条件激活口：工具可按当前运行身份决定本步是否可见与可用（默认回落无参 isAvailable）。
    suspend fun isAvailableFor(identity: TurnIdentity): Boolean = isAvailable()

    // call = 本次调用的完整身份（会话/锚/唤醒源随实参下传）；工具体只认 call，不读协程环境。
    suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent

    // 审批卡上展示的人读原文（默认 = 工具名 + 入参 JSON）；危险工具可覆写为命令原文。
    fun approvalDisplay(arguments: JsonObject): String = "${
        definition.name
    } ${arguments}"
}

// 可插拔工具底层执行器端口：默认实现直接带超时调用 Tool.invoke；支持替换为沙箱包装或 PTC/CodeMode 执行器。
fun interface ToolExecutor {
    suspend fun execute(context: ToolCallContext): ToolResultContent
}

// 动态 ComfyUI 工作流快照提供者（隔离在 domain/tool 侧，避免把 ComfyOffer 倒灌进 core:model 的 ToolDefinition）。
interface ComfyOfferTool : Tool {
    suspend fun resolveComfyOffer(config: com.mine.mio.core.model.SessionConfig?): com.mine.mio.core.comfy.ComfyOffer?
}
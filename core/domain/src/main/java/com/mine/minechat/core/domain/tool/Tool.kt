package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import kotlinx.serialization.json.JsonObject

/** 一个可执行工具（本地或 MCP）：声明 + 执行。本地与 MCP 统一成此抽象，差异只在 [invoke] 落点（进程内函数 vs 远程 server）。 */
interface Tool {
    val definition: ToolDefinition

    suspend fun invoke(arguments: JsonObject): ToolResultContent

    /**
     * P3：审批卡上展示的人读原文（默认 = 工具名 + 入参 JSON）。
     * 危险工具覆写为命令原文/等价表述——审批卡内容由工具声明，**闸门位置由管道统一**。
     */
    fun approvalDisplay(arguments: JsonObject): String = "${
        definition.name
    } ${arguments}"
}
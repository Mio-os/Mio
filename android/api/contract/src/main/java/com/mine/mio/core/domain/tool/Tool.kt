package com.mine.mio.core.domain.tool

import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import kotlinx.serialization.json.JsonObject

// 工具投影契约（本地 / MCP / 插件统一声明与调用口）。
interface Tool {
    val definition: ToolDefinition

    suspend fun definitionFor(config: com.mine.mio.core.model.SessionConfig?): ToolDefinition = definition

    suspend fun isAvailable(): Boolean = true

    suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent

    fun approvalDisplay(arguments: JsonObject): String = "${
        definition.name
    } ${arguments}"
}

package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ToolResultContent
import kotlinx.serialization.json.JsonObject

/** 工具分发：name → 查目录 → invoke → 结果。 */
interface ToolDispatcher {
    suspend fun dispatch(name: String, arguments: JsonObject): ToolResultContent
}
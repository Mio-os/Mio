package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ToolResultContent
import kotlinx.serialization.json.JsonObject

// 工具分发：name → 查目录 → 按 identity 构造调用身份 → invoke → 结果。
// identity 由生成链显式下传（TurnIdentity 快照）；callId = 服务商原样调用 id，直调可空。
interface ToolDispatcher {
    suspend fun filterOffers(
        identity: TurnIdentity,
        definitions: List<com.mine.minechat.core.model.ToolDefinition>,
    ): List<com.mine.minechat.core.model.ToolDefinition> = definitions

    suspend fun dispatch(
        name: String,
        arguments: JsonObject,
        identity: TurnIdentity,
        callId: String? = null,
    ): ToolResultContent
}
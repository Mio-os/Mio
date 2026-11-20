package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.RunSource
import kotlinx.serialization.json.JsonObject

// 一次工具调用的完整身份：目标工具 + 实参 + 派发归属（会话/终稿锚/唤醒源/根会话/goal 轮/调用 id）。
// 由派发链从 TurnIdentity 构造，随 invoke 实参进工具体——身份是数据不是环境，漏传编译不过。
// sessionId 空串 = 无会话直调哨兵；需要会话的工具对空串给可读错误。
data class ToolCallContext(
    val tool: Tool,
    val name: String,
    val arguments: JsonObject,
    val sessionId: String,
    val replyId: String? = null,
    val runSource: RunSource? = null,
    val rootSessionId: String? = null,
    val goalRound: Int? = null,
    // 服务商原样工具调用 id（审批/审计用；直调路径可空）
    val callId: String? = null,
    val toolScopeId: String? = null,
    val permission: com.mine.minechat.core.model.SessionPermission = com.mine.minechat.core.model.SessionPermission.GUARDED,
    val permissionEnvironment: PermissionEnvironment? = null,
    val context: com.mine.minechat.core.model.RunContext = com.mine.minechat.core.model.RunContext(),
    val workspace: com.mine.minechat.core.domain.workspace.WorkspaceRun? = null,
    val workspaceConfig: com.mine.minechat.core.model.SessionConfig? = null,

    val toolRound: Int? = null,
    val flowTaskId: String? = null,
    val userMessageId: String? = null,
    val comfyOffer: com.mine.minechat.core.comfy.ComfyOffer? = null,
    val acceptsRequiredReceipts: Boolean = false,
    val regenerateId: String? = null,
    val replyParentId: String? = null,
) {
    val runtimeConfig get() = context.overrideConfig
}

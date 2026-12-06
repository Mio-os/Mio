package com.mine.mio.core.domain.tool

import com.mine.mio.core.model.RunSource

// 当前生成段的派发身份：会话与消息锚、唤醒事实、宿主授权上下文。
// 由执行体从 TurnRequest 构造、显式下传到每个工具调用——工具体只认数据，不读协程环境。
// sessionId 空串 = 无会话直调哨兵（后台任务/测试）；rootSessionId null = 自根（主会话/直调），子代理传父会话 id。
data class TurnIdentity(
    val sessionId: String,
    val replyId: String? = null,
    val runSource: RunSource? = null,
    val rootSessionId: String? = null,
    // goal 续轮的轮号（#71 M4 预留；普通轮 null）
    val goalRound: Int? = null,
    val toolScopeId: String? = null,
    val context: com.mine.mio.core.model.RunContext = com.mine.mio.core.model.RunContext(),
    val offeredToolNames: Set<String>? = null,
    val workspace: com.mine.mio.core.domain.workspace.WorkspaceRun? = null,
    val workspaceConfig: com.mine.mio.core.model.SessionConfig? = null,

    val userMessageId: String? = null,
    val toolRound: Int? = null,
    val flowTaskId: String? = null,
    val comfyOffers: Map<String,com.mine.mio.core.comfy.ComfyOffer> = emptyMap(),
    val acceptsRequiredReceipts: Boolean = false,
    val assistantId: String? = null,
    val runId: String? = null,
    // 子代理精细化作用域（P1-3）：工具名白名单（与父可用集取交集）与权限上限（只收不放）。
    val allowedToolNames: Set<String>? = null,
    val maxPermissionMode: com.mine.mio.core.model.SessionPermission? = null,
    val mediaCapabilities: com.mine.mio.core.model.ModelMediaCapabilities? = null,
) {
    val runtimeConfig get() = context.overrideConfig
}

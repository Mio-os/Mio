package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.RunSource

// 一轮生成的派发身份：会话 + 终稿锚 + 唤醒源 + 根会话 + goal 轮号。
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
    val permissionGrantId: String? = null,
    val interactiveDelegation: Boolean = false,
    val offeredToolNames: Set<String>? = null,
    val workspace: com.mine.minechat.core.domain.workspace.WorkspaceRun? = null,
    val workspaceConfig: com.mine.minechat.core.model.SessionConfig? = null,
    val runtimeConfig: com.mine.minechat.core.model.SessionConfig? = null,
    val userMessageId: String? = null,
)

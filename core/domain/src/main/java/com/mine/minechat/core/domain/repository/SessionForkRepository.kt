package com.mine.minechat.core.domain.repository

// 会话分叉仓库：消息树的整棵/窗口拷贝（2026-11-09 派发统一立法）。
// branch = 侧边栏「创建分支」全量拷贝（含压缩前历史与全部版本组）；
// forkWindow = 子代理派发的窗口 fork（选中链上的消息按原结构拷进子会话）。
interface SessionForkRepository {

    // 创建分支：完整拷贝会话行 + 配置快照 + 整棵消息树（全部版本/摘要行/压缩前历史）。
    // 返回新会话 id；源会话不存在返回 null。
    suspend fun branchSession(sourceId: String): String?

    // 窗口 fork：把 messageIds（源会话选中的消息，链序）按原结构拷进目标会话。
    // 首条挂 null 成根，其余逐条挂前一条新行；目标会话须已存在且为空树。requireComplete 在源消息已删除时中止复制。
    suspend fun forkWindow(sourceSessionId: String, targetSessionId: String, messageIds: List<String>, requireComplete: Boolean = false)

    // 全量 fork：整棵消息树（全部版本组/摘要行/压缩前历史）按原结构拷进已存在的目标会话
    // （自动化 CHILD × 指定会话：「copy 整个主会话然后进行处理」）。目标须存在且为空树。
    suspend fun forkFull(sourceSessionId: String, targetSessionId: String)
}

package com.mine.minechat.feature.chat

/**
 * 会话删除后的内存清场（删除用例专用；自 [ChatSessionManager] 拆出——该文件已顶 300 行硬门）。
 *
 * 删除是**进程级**动作：页面可能还持有旧缓存，切换收集器也可能晚一拍跑
 * `switchSession(null)`。故这里先登记 [ChatSessionManager.deletedSessions]，再丢弃
 * 缓存/草稿/滚动位置——`switchSession` 的草稿回存与记忆沉淀触发都以墓碑为门卫，
 * 不会把已删会话的内容又写回内存。
 */
internal fun ChatSessionManager.evictSession(sessionId: String) {
    deletedSessions += sessionId
    cacheBySession.remove(sessionId)
    sessionDrafts.remove(sessionId)
    sessionScrolls.remove(sessionId)
}
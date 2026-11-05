package com.mine.minechat.feature.chat

// 会话删除后的内存清场（删除用例专用）：先登记墓碑（deletedSessions），再丢弃缓存/草稿/滚动位置——
// 切换收集器晚一拍跑 switchSession 时以墓碑为门卫，不会把已删会话的内容写回内存。
internal fun ChatSessionManager.evictSession(sessionId: String) {
    deletedSessions += sessionId
    cacheBySession.remove(sessionId)
    sessionDrafts.remove(sessionId)
    sessionScrolls.remove(sessionId)
}
package com.mine.mio.core.domain.session

import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.SessionType

data class ConversationMemoryOwner(val sessionId: String?, val workspaceId: String?)

// 派发源会在续聊时变化，记忆归属只由持久化的会话树决定（逻辑三层：全局 / 工作区 / 会话）。
suspend fun SessionRepository.resolveMemoryOwner(sessionId: String): ConversationMemoryOwner? {
    if (sessionId.isBlank()) return null
    var session = getById(sessionId) ?: return null
    val visited = mutableSetOf<String>()
    while (true) {
        val parentId = session.parentSessionId ?: break
        if (!visited.add(session.id)) return null
        session = getById(parentId) ?: return null
    }
    // 无父会话的沉淀记录来自全局任务，只开放全局记忆。
    if (session.sessionType == SessionType.SUBAGENT) return ConversationMemoryOwner(null, null)
    val workspaceId = session.config?.workspaceId?.takeIf { it.isNotBlank() }
        ?: session.config?.containerId?.takeIf { it.isNotBlank() }
    return ConversationMemoryOwner(session.id, workspaceId)
}

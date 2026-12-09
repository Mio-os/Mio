package com.mine.mio.core.domain.session

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession

// 会话任务解析口：sessionId → 会话 + 可选挂载角色卡（不挂载或已删角色卡均合法，返回 assistant = null）。
interface SessionTaskResolver {
    suspend fun resolve(sessionId: String, assistantId: String? = null): SessionResolution
}

// 解析产物：会话 + 可选角色卡（成功）或会话缺失。
sealed class SessionResolution {
    data class Resolved(val session: ChatSession, val assistant: Assistant?) : SessionResolution() {
        val effectiveAssistant: Assistant get() = assistant ?: Assistant.NONE
        val config get() = AgentConfigResolver.forSession(session)
    }

    enum class Reason { SESSION_MISSING }
    data class Failed(val reason: Reason) : SessionResolution()
}

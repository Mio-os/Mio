package com.mine.mio.core.memory.tool

import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.ConversationMemoryOwner
import com.mine.mio.core.domain.session.resolveMemoryOwner
import com.mine.mio.core.domain.tool.ToolCallContext

internal interface MemoryContextResolver {
    suspend fun sessionId(): String?
    suspend fun workspaceId(): String?
}

// 本轮执行身份决定从哪条会话查树，存储的父子关系与工作区绑定决定共享记忆归属。
internal class CallMemoryContextResolver(
    private val sessions: SessionRepository,
    private val call: ToolCallContext,
) : MemoryContextResolver {

    private var owner: ConversationMemoryOwner? = null
    private var resolved = false

    private suspend fun owner(): ConversationMemoryOwner? {
        if (!resolved) {
            owner = sessions.resolveMemoryOwner(call.sessionId)
            resolved = true
        }
        return owner
    }

    override suspend fun sessionId(): String? = owner()?.sessionId

    override suspend fun workspaceId(): String? = owner()?.workspaceId
}

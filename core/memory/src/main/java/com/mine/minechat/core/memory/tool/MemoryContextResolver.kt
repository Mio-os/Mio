package com.mine.minechat.core.memory.tool

import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.ConversationMemoryOwner
import com.mine.minechat.core.domain.session.resolveMemoryOwner
import com.mine.minechat.core.domain.tool.ToolCallContext

internal interface MemoryContextResolver {
    suspend fun sessionId(): String?
    suspend fun assistantId(): String?
}

// 本轮执行身份决定从哪条会话查树，存储的父子关系决定共享记忆归属。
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

    override suspend fun assistantId(): String? = owner()?.assistantId
}

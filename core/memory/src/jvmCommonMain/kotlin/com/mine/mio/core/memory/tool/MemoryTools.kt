package com.mine.mio.core.memory.tool

import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.ConversationMemoryOwner
import com.mine.mio.core.domain.session.resolveMemoryOwner
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext

// memory 组工具装配（2026-11-09 派发统一）：四件全套进组——主聊天勾选可用，记忆沉淀子代理的
// SessionConfig 默认也勾本组（用户进子会话可编辑增删）；语境一律从调用身份解析，不吃全局选中。
fun memoryTools(
    sessions: SessionRepository,
    runs: MemoryToolRuns,
    automation: com.mine.mio.core.domain.repository.AutomationRepository,
): List<Tool> = runs.tools() + StorySceneTool(sessions, automation)

internal fun memoryFileTools(
    sessions: SessionRepository,
    repo: MemoryRepository,
    owner: MemoryContextResolver? = null,
): List<Tool> = listOf(
    MemoryReadTool(sessions, repo, owner), MemoryWriteTool(sessions, repo, owner),
    MemoryEditTool(sessions, repo, owner), MemoryDeleteTool(sessions, repo, owner),
)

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

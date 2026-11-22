package com.mine.mio.core.memory.tool

import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.Tool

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

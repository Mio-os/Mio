package com.mine.minechat.core.memory.tool

import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.Tool

// memory 组工具装配（2026-11-09 派发统一）：四件全套进组——主聊天勾选可用，记忆沉淀子代理的
// SessionConfig 默认也勾本组（用户进子会话可编辑增删）；语境一律从调用身份解析，不吃全局选中。
fun memoryTools(
    sessions: SessionRepository,
    memoryRepo: MemoryRepository,
    automation: com.mine.minechat.core.domain.repository.AutomationRepository,
): List<Tool> = listOf(
    MemoryReadTool(sessions, memoryRepo),
    MemoryWriteTool(sessions, memoryRepo),
    MemoryEditTool(sessions, memoryRepo),
    MemoryDeleteTool(sessions, memoryRepo),
    StorySceneTool(sessions, automation),
)

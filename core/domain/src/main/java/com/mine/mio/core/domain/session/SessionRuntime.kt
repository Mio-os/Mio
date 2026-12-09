package com.mine.mio.core.domain.session

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.SessionConfig

// 工具执行时的会话事实：助手身份 + 会话 config 快照；缺快照回退助手级 config。
data class SessionRuntime(
    val assistant: Assistant,
    val config: SessionConfig,
)

// 解析一次工具调用所属会话：sessionId 由调用方从 ToolCallContext 显式传入（空/null = 回退全局选中，测试/直调用），
// 无会话行时回退当前助手。
suspend fun resolveSessionRuntime(
    sessionId: String?,
    selection: ChatSelection,
    sessionRepo: SessionRepository,
    assistantRepo: AssistantRepository,
    runtimeConfig: SessionConfig? = null,
): SessionRuntime? {
    val session = sessionId?.takeIf { it.isNotBlank() }?.let { sessionRepo.getById(it) }
    if (runtimeConfig != null && session == null) return null
    val assistantId = session?.assistantId?.takeIf { it.isNotBlank() } ?: selection.currentAssistantId.value
    val assistant = assistantId.takeIf { it.isNotBlank() }?.let { assistantRepo.getById(it) }
    if (session == null && assistant == null) return null
    return SessionRuntime(
        assistant = assistant ?: Assistant.NONE,
        config = runtimeConfig ?: AgentConfigResolver.sessionSnapshot(session?.config),
    )
}
package com.mine.minechat.core.domain.session

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.SessionConfig
import kotlin.coroutines.coroutineContext

// 工具执行时的会话事实：助手身份 + 会话 config 快照；缺快照回退助手级 config。
data class SessionRuntime(
    val assistant: Assistant,
    val config: SessionConfig,
)

// 解析当前工具调用所属会话（优先 AgentSessionContext，测试/直调回退全局选中），
// 无会话行时回退当前助手。
suspend fun resolveSessionRuntime(
    selection: ChatSelection,
    sessionRepo: SessionRepository,
    assistantRepo: AssistantRepository,
): SessionRuntime? {
    val sessionId = coroutineContext[AgentSessionContext]?.sessionId ?: selection.selectedSessionId.value
    val session = sessionId?.let { sessionRepo.getById(it) }
    val assistantId = session?.assistantId?.takeIf { it.isNotBlank() } ?: selection.currentAssistantId.value
    if (assistantId.isBlank()) return null
    val assistant = assistantRepo.getById(assistantId) ?: return null
    return SessionRuntime(
        assistant = assistant,
        config = session?.config ?: SessionConfig.of(assistant),
    )
}
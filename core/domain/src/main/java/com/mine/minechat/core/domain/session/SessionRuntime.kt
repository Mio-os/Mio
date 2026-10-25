package com.mine.minechat.core.domain.session

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.SessionConfig
import kotlin.coroutines.coroutineContext

/**
 * 工具执行时的「会话事实」：助手身份 + **会话 config 快照**（#47 零引用链）。
 * [config] 缺快照（新聊天 / 坏 JSON）= `SessionConfig.of(assistant)`，只在缺会话时回退助手一次。
 */
data class SessionRuntime(
    val assistant: Assistant,
    val config: SessionConfig,
)

/**
 * 解析**当前工具调用**所属会话，而不是全局选中：
 *  - 生成期由 [AgentSessionContext] 提供会话 id（主聊天/子代理/重生成都带）；
 *  - 非生成上下文（测试/直调）回退 `ChatSelection.selectedSessionId`；
 *  - 会话行存在时按 `session.assistantId` 取助手，避免生成期间用户切会话读错人；
 *  - 无会话行时回退当前助手（与 `PromptRouteResolver.effectiveConfig` 哨兵同口径）。
 */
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
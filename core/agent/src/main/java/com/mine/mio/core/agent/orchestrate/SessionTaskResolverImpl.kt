package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.SessionResolution
import com.mine.mio.core.domain.session.SessionTaskResolver

// 会话任务解析实现（服务化方案 T9.1）：会话 → 助手（显式 id 优先，回退会话归属）；纯 JVM，仓库接口注入。
class SessionTaskResolverImpl(
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
) : SessionTaskResolver {
    override suspend fun resolve(sessionId: String, assistantId: String?): SessionResolution {
        val session = sessionRepo.getById(sessionId)
            ?: return SessionResolution.Failed(SessionResolution.Reason.SESSION_MISSING)
        val targetAssistantId = assistantId?.takeIf { it.isNotBlank() } ?: session.assistantId.takeIf { it.isNotBlank() }
        val assistant = targetAssistantId?.let { assistantRepo.getById(it) }
        // 派发任务续聊仍按冻结的任务预设运行，兼容继承过旧父流程的执行会话。
        val executionSession = if (session.dispatchedByAutomation) {
            session.copy(config = AgentConfigResolver.forDelegation(AgentConfigResolver.forSession(session)))
        } else session
        return SessionResolution.Resolved(executionSession, assistant)
    }
}

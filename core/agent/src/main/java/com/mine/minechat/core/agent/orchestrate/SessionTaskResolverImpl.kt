package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionResolution
import com.mine.minechat.core.domain.session.SessionTaskResolver
import com.mine.minechat.core.model.RunMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SessionType

// 会话任务解析实现（服务化方案 T9.1）：会话 → 助手（显式 id 优先，回退会话归属）；纯 JVM，仓库接口注入。
class SessionTaskResolverImpl(
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
) : SessionTaskResolver {
    override suspend fun resolve(sessionId: String, assistantId: String?): SessionResolution {
        val session = sessionRepo.getById(sessionId)
            ?: return SessionResolution.Failed(SessionResolution.Reason.SESSION_MISSING)
        val assistant = assistantRepo.getById(assistantId ?: session.assistantId)
            ?: return SessionResolution.Failed(SessionResolution.Reason.ASSISTANT_MISSING)
        // 沉淀会话按专用预设处理与续聊，包括继承过旧父流程模式的会话。
        val executionSession = if (session.sessionType == SessionType.MEMORY) {
            session.copy(config = (session.config ?: SessionConfig.of(assistant)).copy(runMode = RunMode.FREE))
        } else session
        return SessionResolution.Resolved(executionSession, assistant)
    }
}

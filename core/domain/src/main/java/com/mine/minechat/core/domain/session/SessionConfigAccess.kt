package com.mine.minechat.core.domain.session

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

@Serializable
data class SessionConfigOwner(val sessionId: String?, val assistantId: String)

/** 按来源会话读取和更新配置，新聊天以打开入口时的助手为归属。 */
class SessionConfigAccess(
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(owner: SessionConfigOwner): Flow<SessionConfig?> {
        val sessionId = owner.sessionId ?: return observeAssistant(owner.assistantId)
        return sessions.observeById(sessionId).flatMapLatest { session ->
            when {
                session == null -> flowOf(null)
                session.config != null -> flowOf(session.config)
                else -> observeAssistant(session.assistantId)
            }
        }
    }

    suspend fun update(owner: SessionConfigOwner, transform: (SessionConfig) -> SessionConfig) {
        val sessionId = owner.sessionId
        if (sessionId == null) {
            val assistant = assistants.getById(owner.assistantId) ?: return
            val current = SessionConfig.of(assistant)
            val next = transform(current)
            if (next != current) assistants.upsert(SessionConfig.applyTo(next, assistant))
            return
        }

        val session = sessions.getById(sessionId) ?: return
        val fallback = session.config ?: assistants.getById(session.assistantId)?.let(SessionConfig::of) ?: return
        sessions.updateConfig(sessionId) { current -> transform(current ?: fallback) }
    }

    private fun observeAssistant(assistantId: String): Flow<SessionConfig?> {
        if (assistantId.isBlank()) return flowOf(null)
        return assistants.assistants.map { assistants.getById(assistantId)?.let(SessionConfig::of) }
            .distinctUntilChanged()
    }
}

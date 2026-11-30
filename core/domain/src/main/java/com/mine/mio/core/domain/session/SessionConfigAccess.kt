package com.mine.mio.core.domain.session

import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.toggleGroupBinding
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

    suspend fun selectPreset(owner: SessionConfigOwner, id: String) = update(owner) { it.copy(presetId = id) }
    suspend fun toggleWorldBook(owner: SessionConfigOwner, id: String) = update(owner) {
        it.copy(worldBookGroupIds = it.worldBookGroupIds.toggleGroupBinding(id, keepLast = true), worldBookEnabled = true)
    }
    suspend fun clearWorldBooks(owner: SessionConfigOwner) = update(owner) { it.copy(worldBookGroupIds = emptyList()) }
    suspend fun toggleRegex(owner: SessionConfigOwner, id: String) = update(owner) {
        it.copy(regexGroupIds = it.regexGroupIds.toggleGroupBinding(id, keepLast = true), regexEnabled = true)
    }
    suspend fun clearRegex(owner: SessionConfigOwner) = update(owner) { it.copy(regexGroupIds = emptyList()) }
    suspend fun setRunMode(owner: SessionConfigOwner, mode: com.mine.mio.core.model.RunMode) =
        update(owner) { it.withRunMode(mode) }
    suspend fun setFlow(owner: SessionConfigOwner, id: String) = update(owner) { it.withFlowId(id) }
    suspend fun setCompressModel(owner: SessionConfigOwner, id: String) = update(owner) { it.withCompressModel(id) }
    suspend fun setCompressPrecompact(owner: SessionConfigOwner, precompact: Boolean) =
        update(owner) { it.withCompressPrecompact(precompact) }
    suspend fun setCompressTrigger(owner: SessionConfigOwner, percent: Int) =
        update(owner) { it.withCompressTrigger(percent) }
    suspend fun setCompressKeep(owner: SessionConfigOwner, percent: Int) =
        update(owner) { it.withCompressKeep(percent) }
    suspend fun setCompressRatio(owner: SessionConfigOwner, ratio: Int) =
        update(owner) { it.withCompressRatio(ratio) }
    suspend fun setCompressParams(owner: SessionConfigOwner, ratio: Int, keep: Int) =
        update(owner) { it.withCompressParams(ratio, keep) }

    private fun observeAssistant(assistantId: String): Flow<SessionConfig?> {
        if (assistantId.isBlank()) return flowOf(null)
        return assistants.assistants.map { assistants.getById(assistantId)?.let(SessionConfig::of) }
            .distinctUntilChanged()
    }
}

package com.mine.mio.core.domain.session

import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.toggleGroupBinding
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.Serializable

@Serializable
data class SessionConfigOwner(val sessionId: String?, val assistantId: String = "")

/** 按二层配置（GLOBAL → SESSION）读取与更新：未建会话直通全局，已建会话读写会话实时覆盖。 */
class SessionConfigAccess(
    private val sessions: SessionRepository,
    private val configs: ConfigRepository,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(owner: SessionConfigOwner): Flow<SessionConfig?> {
        val sessionId = owner.sessionId ?: return configs.observeGlobal()
        return sessions.observeById(sessionId).flatMapLatest { session ->
            when {
                session == null -> flowOf(null)
                session.config != null -> flowOf(session.config)
                else -> configs.observeGlobal()
            }
        }
    }

    suspend fun update(owner: SessionConfigOwner, transform: (SessionConfig) -> SessionConfig) {
        val sessionId = owner.sessionId
        if (sessionId == null) {
            configs.updateGlobal(transform)
            return
        }
        val session = sessions.getById(sessionId) ?: return
        val fallback = session.config ?: configs.global()
        sessions.updateConfig(sessionId) { current -> transform(current ?: fallback) }
    }

    suspend fun resetToGlobal(owner: SessionConfigOwner) {
        val sessionId = owner.sessionId ?: return
        sessions.resetConfigToGlobal(sessionId)
    }

    suspend fun selectPreset(owner: SessionConfigOwner, id: String) = update(owner) { it.copy(presetId = id) }
    suspend fun toggleRegex(owner: SessionConfigOwner, id: String) = update(owner) {
        it.copy(regexGroupIds = it.regexGroupIds.toggleGroupBinding(id, keepLast = true), regexEnabled = true)
    }
    suspend fun clearRegex(owner: SessionConfigOwner) = update(owner) { it.copy(regexGroupIds = emptyList()) }
    suspend fun setCompressModel(owner: SessionConfigOwner, id: String) = update(owner) { it.withCompressModel(id) }
    suspend fun setCompressPrecompactPercent(owner: SessionConfigOwner, percent: Int) =
        update(owner) { it.withCompressPrecompactPercent(percent) }
    suspend fun setCompressTrigger(owner: SessionConfigOwner, percent: Int) =
        update(owner) { it.withCompressTrigger(percent) }
    suspend fun setCompressKeep(owner: SessionConfigOwner, percent: Int) =
        update(owner) { it.withCompressKeep(percent) }
    suspend fun setCompressRatio(owner: SessionConfigOwner, ratio: Int) =
        update(owner) { it.withCompressRatio(ratio) }
    suspend fun setCompressParams(owner: SessionConfigOwner, ratio: Int, keep: Int) =
        update(owner) { it.withCompressParams(ratio, keep) }

    suspend fun setSandboxMode(owner: SessionConfigOwner, mode: String) =
        update(owner) { it.copy(sandboxMode = if (mode == "strict") "strict" else "off") }

    suspend fun setSandboxNetwork(owner: SessionConfigOwner, policy: String) =
        update(owner) { it.copy(sandboxNetwork = if (policy == "deny") "deny" else "inherit") }

    suspend fun setAutoCheckpoints(owner: SessionConfigOwner, enabled: Boolean) =
        update(owner) { it.copy(autoCheckpoints = enabled) }
}

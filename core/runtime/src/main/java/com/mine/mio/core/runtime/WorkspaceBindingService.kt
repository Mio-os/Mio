package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.domain.workspace.WorkspaceRebinder
import com.mine.mio.core.model.SessionConfig
import java.util.UUID

class WorkspaceBindingService(
    private val runtime: AgentRuntime,
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
    private val workEnvs: WorkEnvRepository,
) : WorkspaceRebinder {
    override suspend fun bind(sessionId: String, workspaceId: String, projectContext: Boolean) {
        val session = sessions.getById(sessionId) ?: return
        val inherited = session.config ?: assistants.getById(session.assistantId)?.let(SessionConfig::of) ?: SessionConfig()
        val enabled = workspaceId.isNotBlank() && projectContext
        val cwdValid = inherited.workspaceCwd.isBlank() ||
            workEnvs.resolveWorkDirectory(workspaceId, inherited.workspaceCwd) != null
        if (inherited.workenvId == workspaceId && inherited.workspaceContext == enabled && cwdValid) return
        var currentBinding: String? = null
        holdSessionTree(
            runtime.awaitReady(),
            sessions,
            setOf(sessionId),
            staleBindingFilter = { id -> if (id == sessionId) currentBinding else null },
        ) {
            sessions.updateConfig(sessionId) { config ->
                val current = config ?: inherited
                val keepCwd = current.workenvId == workspaceId &&
                    (current.workspaceCwd.isBlank() || cwdValid)
                val nextBinding = UUID.randomUUID().toString()
                currentBinding = nextBinding
                current.copy(
                    workenvId = workspaceId,
                    workspaceCwd = if (keepCwd) current.workspaceCwd else "",
                    workspaceContext = enabled,
                    workspaceBindingId = nextBinding,
                )
            }
        }
    }

    override suspend fun changeDirectory(sessionId: String, workspaceId: String, path: String): Boolean {
        val session = sessions.getById(sessionId) ?: return false
        val inherited = session.config ?: assistants.getById(session.assistantId)?.let(SessionConfig::of) ?: return false
        if (inherited.workenvId != workspaceId) return false
        val directory = if (path.isBlank()) {
            ""
        } else {
            workEnvs.resolveWorkDirectory(workspaceId, path) ?: return false
        }
        if (inherited.workspaceCwd == directory) return true
        var updated = false
        holdSessionTree(
            runtime.awaitReady(),
            sessions,
            setOf(sessionId),
            staleBindingFilter = { id -> if (id == sessionId) inherited.workspaceBindingId else null },
        ) {
            sessions.updateConfig(sessionId) { config ->
                val current = config ?: inherited
                if (current.workenvId != workspaceId || current.workspaceBindingId != inherited.workspaceBindingId) current
                else current.copy(workspaceCwd = directory).also { updated = true }
            }
        }
        return updated
    }

}

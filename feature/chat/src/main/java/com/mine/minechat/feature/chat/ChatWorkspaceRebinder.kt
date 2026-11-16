package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.domain.workspace.WorkspaceRebinder
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.model.DEFAULT_WORKSPACE_CWD
import com.mine.minechat.core.model.SessionConfig
import java.util.UUID
import kotlinx.coroutines.flow.first

internal class ChatWorkspaceRebinder(
    private val kernel: AgentKernel,
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
    private val workEnvs: WorkEnvRepository,
    private val scopedHosts: ChatScopedHostFactory,
) : WorkspaceRebinder {
    override suspend fun bind(sessionId: String, workspaceId: String, projectContext: Boolean) {
        val session = sessions.getById(sessionId) ?: return
        val inherited = session.config ?: assistants.getById(session.assistantId)?.let(SessionConfig::of) ?: SessionConfig()
        val enabled = workspaceId.isNotBlank() && projectContext
        if (inherited.workenvId == workspaceId && inherited.workspaceContext == enabled) return
        stopTree(setOf(sessionId)) {
            sessions.updateConfig(sessionId) { config ->
                val current = config ?: inherited
                current.copy(
                    workenvId = workspaceId,
                    workspaceCwd = if (current.workenvId == workspaceId) current.workspaceCwd else DEFAULT_WORKSPACE_CWD,
                    workspaceContext = enabled,
                    workspaceBindingId = UUID.randomUUID().toString(),
                )
            }
        }
    }

    override suspend fun changeDirectory(sessionId: String, workspaceId: String, path: String): Boolean {
        val session = sessions.getById(sessionId) ?: return false
        val inherited = session.config ?: assistants.getById(session.assistantId)?.let(SessionConfig::of) ?: return false
        if (inherited.workenvId != workspaceId) return false
        val directory = workEnvs.resolveWorkDirectory(workspaceId, path) ?: return false
        if (inherited.workspaceCwd == directory) return true
        var updated = false
        stopTree(setOf(sessionId)) {
            sessions.updateConfig(sessionId) { config ->
                val current = config ?: inherited
                if (current.workenvId != workspaceId || current.workspaceBindingId != inherited.workspaceBindingId) current
                else current.copy(workspaceCwd = directory).also { updated = true }
            }
        }
        return updated
    }

    private suspend fun stopTree(level: Set<String>, change: suspend () -> Unit) {
        if (level.isEmpty()) {
            change()
            return
        }
        kernel.reconfigureSessions(level) {
            val children = level.flatMap { parent -> sessions.observeChildren(parent).first().map { it.id } }.toSet()
            val onHeld: suspend () -> Unit = { stopTree(children, change) }
            val scopedReconfiguration = level.toList().foldRight(onHeld) { id, next ->
                val scoped = scopedHosts.find(id)?.turnKernel
                if (scoped == null) next else ({ scoped.reconfigureSessions(setOf(id), next) })
            }
            scopedReconfiguration()
        }
    }
}

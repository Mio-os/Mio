package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.workspace.WorkspaceRebinder
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.model.SessionConfig
import java.util.UUID
import kotlinx.coroutines.flow.first

internal class ChatWorkspaceRebinder(
    private val kernel: AgentKernel,
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
) : WorkspaceRebinder {
    override suspend fun bind(sessionId: String, workspaceId: String, projectContext: Boolean) {
        val session = sessions.getById(sessionId) ?: return
        val inherited = session.config ?: assistants.getById(session.assistantId)?.let(SessionConfig::of) ?: SessionConfig()
        val enabled = workspaceId.isNotBlank() && projectContext
        if (inherited.workenvId == workspaceId && inherited.workspaceContext == enabled) return
        stopTree(setOf(sessionId)) {
            sessions.updateConfig(sessionId) { config ->
                (config ?: inherited).copy(
                    workenvId = workspaceId,
                    workspaceContext = enabled,
                    workspaceBindingId = UUID.randomUUID().toString(),
                )
            }
        }
    }

    private suspend fun stopTree(level: Set<String>, change: suspend () -> Unit) {
        if (level.isEmpty()) {
            change()
            return
        }
        kernel.reconfigureSessions(level) {
            val children = level.flatMap { parent -> sessions.observeChildren(parent).first().map { it.id } }.toSet()
            stopTree(children, change)
        }
    }
}

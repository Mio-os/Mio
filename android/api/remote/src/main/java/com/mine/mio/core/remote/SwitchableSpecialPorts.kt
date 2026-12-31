@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mine.mio.core.remote

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.session.AgentInteractions
import com.mine.mio.core.domain.session.InteractionClient
import com.mine.mio.core.domain.workspace.WorkspaceRebinder
import com.mine.mio.core.model.SessionConfig
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * 仅存的 2 个含真实编排逻辑的专用适配器（其余 69 个纯分流端口统一由 `SwitchablePortFactory` 托管）：
 * 1) [SwitchableAgentInteractions]：节点热切时自动关闭旧会话挂载并重连新节点；
 * 2) [SwitchableWorkspaceRebinder]：远端模式下走会话配置编排，本机模式直调本机 `WorkspaceRebinder`。
 */
class SwitchableAgentInteractions(private val router: BackendRouter) : AgentInteractions {
    override suspend fun attach(sessionId: String): InteractionClient {
        val localScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val currentClient = MutableStateFlow<InteractionClient?>(null)
        val job = localScope.launch {
            router.activeClient.collectLatest { client ->
                val attached = runSuspendCatching { client.agent.interactions.attach(sessionId) }.getOrNull()
                currentClient.value = attached
                try {
                    awaitCancellation()
                } finally {
                    if (currentClient.value === attached) currentClient.value = null
                    runCatching { attached?.close() }
                }
            }
        }
        return object : InteractionClient {
            override val rootSessionId: String = sessionId
            override val questions = currentClient.flatMapLatest { it?.questions ?: flowOf(emptyList()) }
            override val approvals = currentClient.flatMapLatest { it?.approvals ?: flowOf(emptyList()) }

            override fun answer(questionId: String, value: String) {
                currentClient.value?.answer(questionId, value)
            }

            override fun resolveApproval(requestId: String, allow: Boolean, rememberPattern: String?) {
                currentClient.value?.resolveApproval(requestId, allow, rememberPattern)
            }

            override fun close() {
                job.cancel()
                val old = currentClient.value
                currentClient.value = null
                runCatching { old?.close() }
                localScope.cancel()
            }
        }
    }
}

class SwitchableWorkspaceRebinder(
    private val router: BackendRouter,
    private val localProvider: (() -> WorkspaceRebinder)? = null,
) : WorkspaceRebinder {
    constructor(router: BackendRouter, local: WorkspaceRebinder) : this(router, { local })

    override suspend fun bind(sessionId: String, workspaceId: String, projectContext: Boolean) {
        val client = router.current
        if (!client.isRemote && localProvider != null) {
            localProvider.invoke().bind(sessionId, workspaceId, projectContext)
            return
        }
        val session = client.chat.sessions.getById(sessionId) ?: return
        val inherited = session.config ?: client.chat.config.global()
        val enabled = workspaceId.isNotBlank() && projectContext
        val cwdValid = inherited.workspaceCwd.isBlank() ||
            resolveDirectory(client, workspaceId, inherited.workspaceCwd) != null
        if (inherited.containerId == workspaceId && inherited.workspaceContext == enabled && cwdValid) return
        client.chat.sessions.updateConfig(sessionId) { cfg ->
            val current = cfg ?: inherited
            val keepCwd = current.containerId == workspaceId &&
                (current.workspaceCwd.isBlank() || cwdValid)
            current.copy(
                containerId = workspaceId,
                workspaceCwd = if (keepCwd) current.workspaceCwd else "",
                workspaceContext = enabled,
                workspaceBindingId = UUID.randomUUID().toString(),
            )
        }
    }

    override suspend fun changeDirectory(sessionId: String, workspaceId: String, path: String): Boolean {
        val client = router.current
        if (!client.isRemote && localProvider != null) {
            return localProvider.invoke().changeDirectory(sessionId, workspaceId, path)
        }
        val session = client.chat.sessions.getById(sessionId) ?: return false
        val inherited = session.config ?: client.chat.config.global()
        if (inherited.containerId != workspaceId) return false
        val directory = if (path.isBlank()) {
            ""
        } else {
            resolveDirectory(client, workspaceId, path) ?: return false
        }
        if (inherited.workspaceCwd == directory) return true
        client.chat.sessions.updateConfig(sessionId) { cfg ->
            (cfg ?: inherited).copy(workspaceCwd = directory)
        }
        return true
    }

    private suspend fun resolveDirectory(client: MioClient, containerId: String, path: String): String? =
        if (containerId.isBlank()) {
            client.assets.hostFs.resolveDefaultDirectory(path)
        } else {
            client.assets.containers.resolveContainerDirectory(containerId, path)
        }
}

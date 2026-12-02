@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mine.mio.core.remote

import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.session.AgentInteractions
import com.mine.mio.core.domain.session.InteractionClient
import com.mine.mio.core.domain.workspace.WorkspaceRebinder
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.UserProfile
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * 仅存的 3 个含真实客户端编排逻辑的专用适配器（其余 68 个纯分流端口统一由 `SwitchablePortFactory` 托管）：
 * 1) [SwitchableAgentInteractions]：节点热切时自动关闭旧会话挂载并重连新节点；
 * 2) [SwitchableWorkspaceRebinder]：远端模式下走会话配置编排，本机模式直调本机 `WorkspaceRebinder`；
 * 3) [SwitchableSettingsRepository]：客户端外观/交互偏好永留本机，仅 5 个 `UserProfileRepository` 成员随节点路由。
 */
class SwitchableAgentInteractions(private val router: BackendRouter) : AgentInteractions {
    override suspend fun attach(sessionId: String): InteractionClient {
        val localScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val currentClient = MutableStateFlow<InteractionClient?>(null)
        val job = localScope.launch {
            router.activeClient.collectLatest { client ->
                val attached = runCatching { client.agent.interactions.attach(sessionId) }.getOrNull()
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
    private val local: WorkspaceRebinder,
) : WorkspaceRebinder {
    override suspend fun bind(sessionId: String, workspaceId: String, projectContext: Boolean) {
        val client = router.current
        if (!client.isRemote) {
            local.bind(sessionId, workspaceId, projectContext)
            return
        }
        val session = client.chat.sessions.getById(sessionId) ?: return
        val inherited = session.config
            ?: client.chat.assistants.getById(session.assistantId)?.let(SessionConfig::of)
            ?: SessionConfig()
        val enabled = workspaceId.isNotBlank() && projectContext
        if (inherited.workenvId == workspaceId && inherited.workspaceContext == enabled) return
        client.chat.sessions.updateConfig(sessionId) { cfg ->
            val current = cfg ?: inherited
            current.copy(
                workenvId = workspaceId,
                workspaceCwd = if (current.workenvId == workspaceId) current.workspaceCwd else "",
                workspaceContext = enabled,
                workspaceBindingId = UUID.randomUUID().toString(),
            )
        }
    }

    override suspend fun changeDirectory(sessionId: String, workspaceId: String, path: String): Boolean {
        val client = router.current
        if (!client.isRemote) {
            return local.changeDirectory(sessionId, workspaceId, path)
        }
        val session = client.chat.sessions.getById(sessionId) ?: return false
        val inherited = session.config
            ?: client.chat.assistants.getById(session.assistantId)?.let(SessionConfig::of)
            ?: SessionConfig()
        if (inherited.workenvId != workspaceId) return false
        val directory = if (path.isBlank()) {
            ""
        } else {
            client.assets.workEnvs.resolveWorkDirectory(workspaceId, path) ?: return false
        }
        if (inherited.workspaceCwd == directory) return true
        client.chat.sessions.updateConfig(sessionId) { cfg ->
            (cfg ?: inherited).copy(workspaceCwd = directory)
        }
        return true
    }
}

class SwitchableSettingsRepository(
    private val local: SettingsRepository,
    private val router: BackendRouter,
) : SettingsRepository by local {
    override val userProfile: Flow<UserProfile> =
        router.activeClient.flatMapLatest { it.system.userProfile.userProfile }

    override fun userProfileSnapshot(): UserProfile = router.current.system.userProfile.userProfileSnapshot()
    override suspend fun setProfileName(name: String) = router.current.system.userProfile.setProfileName(name)
    override suspend fun setProfileAvatar(avatar: String) = router.current.system.userProfile.setProfileAvatar(avatar)
    override suspend fun setProfilePersona(persona: String) = router.current.system.userProfile.setProfilePersona(persona)
}

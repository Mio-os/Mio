package com.mine.mio.core.remote

import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.McpAppResource
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpOAuthResult
import com.mine.mio.core.domain.tool.McpServerStatus
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.PermissionEnvironment
import com.mine.mio.core.domain.tool.PermissionEnvironmentSource
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.VercelGateway
import com.mine.mio.core.domain.tool.VercelGatewayResult
import com.mine.mio.core.domain.workspace.WorkspaceSourcesInspector
import com.mine.mio.core.domain.workspace.WorkspaceSourcesSnapshot
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.UserProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableBackgroundJobCenter(private val router: BackendRouter) : BackgroundJobCenter {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    override val jobs: StateFlow<List<BackgroundJobSnapshot>> =
        router.activeBackend.flatMapLatest { it.backgroundJobs.jobs }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override suspend fun readOutput(id: String): String = router.current.backgroundJobs.readOutput(id)
    override fun cancel(id: String) = router.current.backgroundJobs.cancel(id)
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableUserProfileRepository(private val router: BackendRouter) : UserProfileRepository {
    override val userProfile: Flow<UserProfile> =
        router.activeBackend.flatMapLatest { it.userProfile.userProfile }

    override fun userProfileSnapshot(): UserProfile = router.current.userProfile.userProfileSnapshot()
    override suspend fun setProfileName(name: String) = router.current.userProfile.setProfileName(name)
    override suspend fun setProfileAvatar(avatar: String) = router.current.userProfile.setProfileAvatar(avatar)
    override suspend fun setProfilePersona(persona: String) = router.current.userProfile.setProfilePersona(persona)
}

// 复合设置仓库：客户端外观与交互偏好永远留本机，节点级 UserProfile 按 BackendRouter 动态路由。
@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableSettingsRepository(
    private val local: SettingsRepository,
    private val router: BackendRouter,
) : SettingsRepository by local {
    override val userProfile: Flow<UserProfile> =
        router.activeBackend.flatMapLatest { it.userProfile.userProfile }

    override fun userProfileSnapshot(): UserProfile = router.current.userProfile.userProfileSnapshot()
    override suspend fun setProfileName(name: String) = router.current.userProfile.setProfileName(name)
    override suspend fun setProfileAvatar(avatar: String) = router.current.userProfile.setProfileAvatar(avatar)
    override suspend fun setProfilePersona(persona: String) = router.current.userProfile.setProfilePersona(persona)
}

class SwitchableToolCatalog(private val router: BackendRouter) : ToolCatalog {
    override fun all(): List<Tool> = router.current.toolCatalog.all()
    override fun findByName(name: String): Tool? = router.current.toolCatalog.findByName(name)
    override suspend fun currentTools(): List<Tool> = router.current.toolCatalog.currentTools()
    override suspend fun resolveTool(name: String): Tool? = router.current.toolCatalog.resolveTool(name)
    override suspend fun refreshMCP(serverIds: List<String>) = router.current.toolCatalog.refreshMCP(serverIds)
}

class SwitchableVercelGateway(private val router: BackendRouter) : VercelGateway {
    override suspend fun search(query: String): VercelGatewayResult = router.current.vercelGateway.search(query)
    override suspend fun fetch(url: String): VercelGatewayResult = router.current.vercelGateway.fetch(url)
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchablePermissionEnvironmentSource(private val router: BackendRouter) : PermissionEnvironmentSource {
    override fun observe(sessionId: String): Flow<PermissionEnvironment> =
        router.activeBackend.flatMapLatest { it.permissionEnvironments.observe(sessionId) }

    override suspend fun get(sessionId: String): PermissionEnvironment =
        router.current.permissionEnvironments.get(sessionId)

    override suspend fun getForRun(sessionId: String, config: SessionConfig?): PermissionEnvironment =
        router.current.permissionEnvironments.getForRun(sessionId, config)
}

class SwitchableWorkspaceSourcesInspector(private val router: BackendRouter) : WorkspaceSourcesInspector {
    override suspend fun inspect(sessionId: String, config: SessionConfig): WorkspaceSourcesSnapshot? =
        router.current.workspaceSources.inspect(sessionId, config)
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableMcpToolRegistry(private val router: BackendRouter) : McpToolRegistry {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val connectionStates: StateFlow<Map<String, McpConnectionState>> =
        router.activeBackend.flatMapLatest { it.mcpToolRegistry.connectionStates }
            .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    override val serverStatuses: StateFlow<Map<String, McpServerStatus>> =
        router.activeBackend.flatMapLatest { it.mcpToolRegistry.serverStatuses }
            .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    override suspend fun listTools(server: McpServer): List<Tool> = router.current.mcpToolRegistry.listTools(server)
    override fun cachedTools(): List<Tool> = router.current.mcpToolRegistry.cachedTools()
    override fun cachedToolCounts(): Map<String, Int> = router.current.mcpToolRegistry.cachedToolCounts()
    override suspend fun check(server: McpServer) = router.current.mcpToolRegistry.check(server)
    override fun invalidate(serverId: String) = router.current.mcpToolRegistry.invalidate(serverId)
    override suspend fun readResource(server: McpServer, uri: String): McpAppResource =
        router.current.mcpToolRegistry.readResource(server, uri)
    override suspend fun callAppTool(server: McpServer, name: String, arguments: JsonObject): JsonElement =
        router.current.mcpToolRegistry.callAppTool(server, name, arguments)
}

@OptIn(ExperimentalCoroutinesApi::class)
class SwitchableMcpOAuthCoordinator(private val router: BackendRouter) : McpOAuthCoordinator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val authorizedServerIds: StateFlow<Set<String>> =
        router.activeBackend.flatMapLatest { it.mcpOAuth.authorizedServerIds }
            .stateIn(scope, SharingStarted.Eagerly, emptySet())

    override val results: SharedFlow<McpOAuthResult> =
        router.activeBackend.flatMapLatest { it.mcpOAuth.results }
            .shareIn(scope, SharingStarted.Eagerly, replay = 0)

    override suspend fun startAuthorization(server: McpServer, wwwAuthenticate: String?): String =
        router.current.mcpOAuth.startAuthorization(server, wwwAuthenticate)

    override suspend fun handleCallback(uri: String): Boolean =
        router.current.mcpOAuth.handleCallback(uri)

    override suspend fun validAccessToken(serverId: String): String? =
        router.current.mcpOAuth.validAccessToken(serverId)

    override suspend fun refreshAccessToken(serverId: String): String? =
        router.current.mcpOAuth.refreshAccessToken(serverId)

    override suspend fun clearToken(serverId: String) =
        router.current.mcpOAuth.clearToken(serverId)
}

internal object NoopBackgroundJobCenter : BackgroundJobCenter {
    override val jobs: StateFlow<List<BackgroundJobSnapshot>> = MutableStateFlow(emptyList())
    override suspend fun readOutput(id: String): String = ""
    override fun cancel(id: String) = Unit
}

internal object NoopUserProfileRepository : UserProfileRepository {
    override val userProfile: Flow<UserProfile> = MutableStateFlow(UserProfile())
    override fun userProfileSnapshot(): UserProfile = UserProfile()
    override suspend fun setProfileName(name: String) = Unit
    override suspend fun setProfileAvatar(avatar: String) = Unit
    override suspend fun setProfilePersona(persona: String) = Unit
}

internal object NoopToolCatalog : ToolCatalog {
    override fun all(): List<Tool> = emptyList()
    override fun findByName(name: String): Tool? = null
    override suspend fun refreshMCP(serverIds: List<String>) = Unit
}

internal object NoopVercelGateway : VercelGateway {
    override suspend fun search(query: String): VercelGatewayResult = VercelGatewayResult.Failure.NOT_CONFIGURED
    override suspend fun fetch(url: String): VercelGatewayResult = VercelGatewayResult.Failure.NOT_CONFIGURED
}

internal object NoopMcpToolRegistry : McpToolRegistry {
    override val connectionStates: StateFlow<Map<String, McpConnectionState>> = MutableStateFlow(emptyMap())
    override suspend fun listTools(server: McpServer): List<Tool> = emptyList()
    override fun cachedTools(): List<Tool> = emptyList()
    override fun cachedToolCounts(): Map<String, Int> = emptyMap()
    override suspend fun check(server: McpServer) = Unit
    override fun invalidate(serverId: String) = Unit
}

internal object NoopPermissionEnvironmentSource : PermissionEnvironmentSource {
    override fun observe(sessionId: String): Flow<PermissionEnvironment> = MutableStateFlow(PermissionEnvironment())
    override suspend fun get(sessionId: String): PermissionEnvironment = PermissionEnvironment()
}

internal object NoopWorkspaceSourcesInspector : WorkspaceSourcesInspector {
    override suspend fun inspect(sessionId: String, config: SessionConfig): WorkspaceSourcesSnapshot? = null
}

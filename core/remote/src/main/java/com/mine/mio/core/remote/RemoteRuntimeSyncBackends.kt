package com.mine.mio.core.remote

import com.mine.mio.core.domain.coroutines.runSuspendCatching

import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.JobArtifact
import com.mine.mio.core.domain.tool.JobCancelAction
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.core.domain.tool.PermissionEnvironment
import com.mine.mio.core.domain.tool.PermissionEnvironmentSource
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.VercelGateway
import com.mine.mio.core.domain.tool.VercelGatewayResult
import com.mine.mio.core.domain.workspace.WorkspaceInstructionNotice
import com.mine.mio.core.domain.workspace.WorkspaceSourcesInspector
import com.mine.mio.core.domain.workspace.WorkspaceSourcesSnapshot
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionStorageAccess
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolExecutionMode
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.UserProfile
import com.mine.mio.core.model.readStreamBounded
import com.mine.mio.core.server.api.BackgroundJobSnapshotDto
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.IdListDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.JobOutputResponseDto
import com.mine.mio.core.server.api.PermissionEnvironmentDto
import com.mine.mio.core.server.api.ToolDefinitionDto
import com.mine.mio.core.server.api.UserProfileDto
import com.mine.mio.core.server.api.UserProfilePatchDto
import com.mine.mio.core.server.api.VercelGatewayRequestDto
import com.mine.mio.core.server.api.VercelGatewayResponseDto
import com.mine.mio.core.server.api.WorkspaceSourcesRequestDto
import com.mine.mio.core.server.api.WorkspaceSourcesResponseDto
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

internal class RemoteBackgroundJobCenter(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val scope: CoroutineScope,
) : BackgroundJobCenter {
    internal val jobsFlow: RemoteCachedFlow<List<BackgroundJobSnapshot>> =
        remoteObservedFlow(stream, InvalidateScopes.BACKGROUND_JOBS) {
            client.get<List<BackgroundJobSnapshotDto>>("/background-jobs").map { it.toDomain() }
        }

    override val jobs: StateFlow<List<BackgroundJobSnapshot>> =
        jobsFlow.stateIn(scope, SharingStarted.Eagerly, emptyList())

    override suspend fun readOutput(id: String): String =
        runSuspendCatching { client.get<JobOutputResponseDto>("/background-jobs/${enc(id)}/output").output }
            .getOrDefault("")

    override fun cancel(id: String) {
        scope.launch {
            runSuspendCatching { client.postEmpty<BoolResponseDto>("/background-jobs/${enc(id)}/cancel") }
            jobsFlow.refreshNow()
        }
    }
}

internal class RemoteUserProfileRepository(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val avatarCacheDir: File,
    diskSlot: SwrDiskSlot<UserProfile>? = null,
) : UserProfileRepository {
    private val cachedAvatarVersion = AtomicReference("")
    private val cachedAvatarPath = AtomicReference("")

    internal val profileFlow: RemoteCachedFlow<UserProfile> =
        remoteObservedFlow(stream, InvalidateScopes.USER_PROFILE, diskSlot = diskSlot) {
            val dto: UserProfileDto = client.get("/user-profile")
            val avatarPath = syncAvatarFile(dto)
            UserProfile(name = dto.name, avatar = avatarPath, persona = dto.persona).also {
                snapshot.set(it)
            }
        }

    private val snapshot = AtomicReference(profileFlow.currentOrNull() ?: UserProfile())

    override val userProfile: Flow<UserProfile> = profileFlow

    override fun userProfileSnapshot(): UserProfile = snapshot.get()

    override suspend fun setProfileName(name: String) {
        val dto: UserProfileDto = client.put("/user-profile", UserProfilePatchDto(name = name))
        applyDto(dto)
        profileFlow.refreshNow()
    }

    override suspend fun setProfilePersona(persona: String) {
        val dto: UserProfileDto = client.put("/user-profile", UserProfilePatchDto(persona = persona))
        applyDto(dto)
        profileFlow.refreshNow()
    }

    override suspend fun setProfileAvatar(avatar: String) {
        if (avatar.isBlank()) {
            val dto: UserProfileDto = client.put("/user-profile", UserProfilePatchDto(clearAvatar = true))
            applyDto(dto)
            profileFlow.refreshNow()
            return
        }
        val file = File(avatar)
        if (!file.isFile) return
        val bytes = withContext(Dispatchers.IO) {
            file.inputStream().use { readStreamBounded(it, maxBytes = 10 * 1024 * 1024, label = "用户头像") }
        }
        val dto: UserProfileDto = client.postBytesForJson("/user-profile/avatar", bytes)
        applyDto(dto)
        profileFlow.refreshNow()
    }

    private suspend fun applyDto(dto: UserProfileDto) {
        val avatarPath = syncAvatarFile(dto)
        snapshot.set(UserProfile(name = dto.name, avatar = avatarPath, persona = dto.persona))
    }

    private suspend fun syncAvatarFile(dto: UserProfileDto): String {
        if (!dto.hasAvatar || dto.avatarVersion.isBlank()) {
            cachedAvatarVersion.set("")
            cachedAvatarPath.set("")
            return ""
        }
        val prevPath = cachedAvatarPath.get()
        if (cachedAvatarVersion.get() == dto.avatarVersion && prevPath.isNotBlank() && File(prevPath).isFile) {
            return prevPath
        }
        val bytes = runSuspendCatching { client.getBytesOrNull("/user-profile/avatar") }.getOrNull() ?: return ""
        val out = withContext(Dispatchers.IO) {
            avatarCacheDir.mkdirs()
            val safeVer = dto.avatarVersion.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val target = File(avatarCacheDir, "avatar_$safeVer.jpg")
            val tmp = File(avatarCacheDir, "avatar_$safeVer.${System.nanoTime()}.tmp")
            try {
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            } catch (t: Throwable) {
                tmp.delete()
                throw t
            }
            target
        }
        cachedAvatarVersion.set(dto.avatarVersion)
        cachedAvatarPath.set(out.absolutePath)
        return out.absolutePath
    }
}

internal class RemoteToolCatalog(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    scope: CoroutineScope,
) : ToolCatalog {
    internal val toolsFlow: RemoteCachedFlow<List<Tool>> =
        remoteObservedFlow(
            stream,
            InvalidateScopes.TOOL_CATALOG,
            InvalidateScopes.TOOLS,
            InvalidateScopes.MCP,
            InvalidateScopes.PLUGINS,
            InvalidateScopes.MCP_RUNTIME,
            InvalidateScopes.WEB_SEARCH,
        ) {
            client.get<List<ToolDefinitionDto>>("/tools/catalog").map { RemoteMetadataTool(it.toDomain()) }
        }

    private val state: StateFlow<List<Tool>> =
        toolsFlow.stateIn(scope, SharingStarted.Eagerly, emptyList())

    override fun all(): List<Tool> = state.value

    override fun findByName(name: String): Tool? = state.value.firstOrNull { it.definition.name == name }

    override suspend fun currentTools(): List<Tool> {
        val loaded = runSuspendCatching {
            client.get<List<ToolDefinitionDto>>("/tools/catalog").map { RemoteMetadataTool(it.toDomain()) }
        }.getOrNull()
        if (loaded != null) {
            toolsFlow.refreshNow()
            return loaded
        }
        return state.value
    }

    override suspend fun resolveTool(name: String): Tool? =
        currentTools().firstOrNull { it.definition.name == name }

    override suspend fun refreshMCP(serverIds: List<String>) {
        if (serverIds.isEmpty()) return
        runSuspendCatching {
            client.post<IdListDto, List<ToolDefinitionDto>>("/tools/catalog/refresh-mcp", IdListDto(serverIds))
            toolsFlow.refreshNow()
        }
    }
}

internal class RemoteVercelGateway(
    private val client: RemoteHttpClient,
) : VercelGateway {
    override suspend fun search(query: String): VercelGatewayResult =
        client.post<VercelGatewayRequestDto, VercelGatewayResponseDto>(
            "/tools/vercel/search",
            VercelGatewayRequestDto(query = query),
        ).toDomain()

    override suspend fun fetch(url: String): VercelGatewayResult =
        client.post<VercelGatewayRequestDto, VercelGatewayResponseDto>(
            "/tools/vercel/fetch",
            VercelGatewayRequestDto(url = url),
        ).toDomain()
}

internal class RemotePermissionEnvironmentSource(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val flowRegistry: RemoteFlowRegistry = RemoteFlowRegistry(stream),
) : PermissionEnvironmentSource {
    override fun observe(sessionId: String): Flow<PermissionEnvironment> =
        flowRegistry.getOrCreate(
            "permEnv:$sessionId",
            InvalidateScopes.SESSIONS,
            InvalidateScopes.WORKENV,
            InvalidateScopes.WORKSPACE,
        ) {
            get(sessionId)
        }

    override suspend fun get(sessionId: String): PermissionEnvironment =
        runSuspendCatching {
            client.get<PermissionEnvironmentDto>("/sessions/${enc(sessionId)}/permission-env").toDomain()
        }.getOrDefault(PermissionEnvironment())
}

internal class RemoteWorkspaceSourcesInspector(
    private val client: RemoteHttpClient,
) : WorkspaceSourcesInspector {
    override suspend fun inspect(sessionId: String, config: SessionConfig): WorkspaceSourcesSnapshot? {
        val dto: WorkspaceSourcesResponseDto = client.post(
            "/workenvs/workspace-sources",
            WorkspaceSourcesRequestDto(sessionId = sessionId, config = config),
        )
        if (!dto.available) return null
        return WorkspaceSourcesSnapshot(
            instructions = dto.instructions.map { it.path to it.enabled },
            skills = dto.skills,
            notices = dto.notices.mapNotNull { n ->
                val reason = WorkspaceInstructionNotice.Reason.entries.firstOrNull { it.name == n.reason }
                    ?: return@mapNotNull null
                WorkspaceInstructionNotice(n.path, reason)
            },
        )
    }
}

internal class RemoteMetadataTool(
    override val definition: ToolDefinition,
) : Tool {
    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent =
        throw UnsupportedOperationException("Remote tool '${definition.name}' executes on server")
}

internal fun BackgroundJobSnapshotDto.toDomain(): BackgroundJobSnapshot = BackgroundJobSnapshot(
    id = id,
    envId = envId,
    command = command,
    state = state,
    startedAt = startedAt,
    finishedAt = finishedAt,
    exit = exit,
    error = error,
    kind = JobKind.entries.firstOrNull { it.name == kind } ?: JobKind.SHELL,
    title = title,
    sessionId = sessionId,
    summary = summary,
    artifacts = artifacts.map { JobArtifact(it.kind, it.uri, it.label) },
    cancelAction = JobCancelAction.entries.firstOrNull { it.name == cancelAction } ?: JobCancelAction.CANCEL,
)

internal fun ToolDefinitionDto.toDomain(): ToolDefinition = ToolDefinition(
    name = name,
    description = description,
    inputSchema = inputSchema,
    source = ToolSource.entries.firstOrNull { it.name == source } ?: ToolSource.LOCAL,
    group = group,
    approval = ToolApprovalPolicy.entries.firstOrNull { it.name == approval } ?: ToolApprovalPolicy.ALLOW,
    access = ToolAccess.entries.firstOrNull { it.name == access } ?: ToolAccess.UNKNOWN,
    executionMode = ToolExecutionMode.entries.firstOrNull { it.name == executionMode } ?: ToolExecutionMode.AUTO,
    timeoutMs = timeoutMs,
    mcpUi = mcpUi,
    requiresInteractionHost = requiresInteractionHost,
    hiddenFromModelCatalog = hiddenFromModelCatalog,
)

private fun VercelGatewayResponseDto.toDomain(): VercelGatewayResult = if (ok) {
    VercelGatewayResult.Success(text = text, sourceUrls = sourceUrls)
} else {
    VercelGatewayResult.Failure.entries.firstOrNull { it.name == failure } ?: VercelGatewayResult.Failure.UPSTREAM
}

private fun PermissionEnvironmentDto.toDomain(): PermissionEnvironment = PermissionEnvironment(
    workspaceId = workspaceId,
    storage = SessionStorageAccess.entries.firstOrNull { it.name == storage } ?: SessionStorageAccess.NONE,
    externalPath = externalPath,
    nativeShell = nativeShell,
    bindingId = bindingId,
    workspacePath = workspacePath,
)

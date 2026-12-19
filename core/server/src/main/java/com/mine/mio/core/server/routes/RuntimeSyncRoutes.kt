package com.mine.mio.core.server.routes

import com.mine.mio.core.domain.session.ActiveBackgroundRun
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.McpAppResource
import com.mine.mio.core.domain.tool.McpOAuthResult
import com.mine.mio.core.domain.tool.McpServerStatus
import com.mine.mio.core.domain.tool.PermissionEnvironment
import com.mine.mio.core.domain.tool.VercelGatewayResult
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerEventBus
import com.mine.mio.core.server.api.ActiveBackgroundRunDto
import com.mine.mio.core.server.api.ApiErrorCodes
import com.mine.mio.core.server.api.BackgroundJobSnapshotDto
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.IdListDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.JobArtifactDto
import com.mine.mio.core.server.api.JobOutputResponseDto
import com.mine.mio.core.server.api.McpAppResourceDto
import com.mine.mio.core.server.api.McpCallAppToolDto
import com.mine.mio.core.server.api.McpCallAppToolResponseDto
import com.mine.mio.core.server.api.McpOAuthCallbackRequestDto
import com.mine.mio.core.server.api.McpOAuthCallbackResponseDto
import com.mine.mio.core.server.api.McpOAuthStartRequestDto
import com.mine.mio.core.server.api.McpOAuthStartResponseDto
import com.mine.mio.core.server.api.McpOAuthStateDto
import com.mine.mio.core.server.api.McpReadResourceDto
import com.mine.mio.core.server.api.McpRuntimeSnapshotDto
import com.mine.mio.core.server.api.McpServerActionDto
import com.mine.mio.core.server.api.McpServerStatusDto
import com.mine.mio.core.server.api.PermissionEnvironmentDto
import com.mine.mio.core.server.api.ToolDefinitionDto
import com.mine.mio.core.server.api.UserProfileDto
import com.mine.mio.core.server.api.UserProfilePatchDto
import com.mine.mio.core.server.api.VercelGatewayRequestDto
import com.mine.mio.core.server.api.VercelGatewayResponseDto
import com.mine.mio.core.server.api.WorkspaceInstructionEntryDto
import com.mine.mio.core.server.api.WorkspaceNoticeDto
import com.mine.mio.core.server.api.WorkspaceSourcesRequestDto
import com.mine.mio.core.server.api.WorkspaceSourcesResponseDto
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun Route.installRuntimeSyncRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    installBackgroundJobRoutes(services, eventBus)
    installUserProfileRoutes(services, eventBus)
    installToolCatalogAndVercelRoutes(services, eventBus)
    installWorkspaceInspectRoutes(services)
    installMcpRuntimeRoutes(services, eventBus)
}

private fun Route.installBackgroundJobRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/background-jobs") {
        get {
            val center = services.backgroundJobs ?: return@get call.respondNotImplemented("backgroundJobs")
            call.respond(center.jobs.value.map { it.toDto() })
        }
        get("/{id}/output") {
            val center = services.backgroundJobs ?: return@get call.respondNotImplemented("backgroundJobs")
            val id = call.requirePathParam("id") ?: return@get
            call.respond(JobOutputResponseDto(center.readOutput(id)))
        }
        post("/{id}/cancel") {
            val center = services.backgroundJobs ?: return@post call.respondNotImplemented("backgroundJobs")
            val id = call.requirePathParam("id") ?: return@post
            center.cancel(id)
            eventBus.invalidate(InvalidateScopes.BACKGROUND_JOBS, id)
            call.respond(BoolResponseDto(true))
        }
    }
    get("/runs/active-automations") {
        val presentation = services.agentPresentation ?: return@get call.respondNotImplemented("agentPresentation")
        call.respond(presentation.activeAutomationRuns.value.map { it.toDto() })
    }
}

private fun Route.installUserProfileRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/user-profile") {
        val allowedRoots = userProfileAvatarAllowedRoots(services.userProfileAvatarDir)
        get {
            val repo = services.userProfile ?: return@get call.respondNotImplemented("userProfile")
            call.respond(repo.userProfile.first().toProfileDto(allowedRoots))
        }
        put {
            val repo = services.userProfile ?: return@put call.respondNotImplemented("userProfile")
            val body = call.receive<UserProfilePatchDto>()
            body.name?.let { repo.setProfileName(it) }
            body.persona?.let { repo.setProfilePersona(it) }
            if (body.clearAvatar) repo.setProfileAvatar("")
            eventBus.invalidate(InvalidateScopes.USER_PROFILE)
            call.respond(repo.userProfile.first().toProfileDto(allowedRoots))
        }
        get("/avatar") {
            val repo = services.userProfile ?: return@get call.respondNotImplemented("userProfile")
            val path = repo.userProfile.first().avatar
            if (path.isBlank()) return@get call.respondNotFound("User avatar not set")
            val file = when (val check = withContext(Dispatchers.IO) { resolveContainedAssetFile(path, allowedRoots) }) {
                is AvatarPathCheck.Allowed -> check.file
                AvatarPathCheck.Missing -> return@get call.respondNotFound("User avatar file missing")
                AvatarPathCheck.Forbidden -> return@get call.respondError(
                    HttpStatusCode.Forbidden,
                    ERROR_CODE_FORBIDDEN,
                    AVATAR_OUTSIDE_ALLOWED_MESSAGE,
                )
            }
            val bytes = withContext(Dispatchers.IO) { readFileBytesBounded(file, MAX_AVATAR_UPLOAD_BYTES) }
                ?: return@get call.respondError(
                    HttpStatusCode.PayloadTooLarge,
                    ERROR_CODE_PAYLOAD_TOO_LARGE,
                    AVATAR_ASSET_TOO_LARGE_MESSAGE,
                )
            val safe = resolveSafeImageAvatarHeaders(bytes)
            call.applyRawFileSecurityHeaders(safe.forceAttachment)
            call.respondBytes(bytes, safe.contentType)
        }
        post("/avatar") {
            val repo = services.userProfile ?: return@post call.respondNotImplemented("userProfile")
            val bytes = when (val read = call.readBoundedBytes(MAX_AVATAR_UPLOAD_BYTES)) {
                is BoundedReadResult.Ok -> read.bytes
                BoundedReadResult.TooLarge -> return@post call.respondError(
                    HttpStatusCode.PayloadTooLarge,
                    ERROR_CODE_PAYLOAD_TOO_LARGE,
                    "Avatar upload exceeds ${MAX_AVATAR_UPLOAD_BYTES / (1024 * 1024)} MiB limit",
                )
            }
            if (bytes.isEmpty()) {
                return@post call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, "Empty avatar bytes")
            }
            val dir = services.userProfileAvatarDir ?: File(System.getProperty("java.io.tmpdir"), "mio-avatars")
            val saved = withContext(Dispatchers.IO) {
                dir.mkdirs()
                val out = File(dir, "user_${System.currentTimeMillis()}.jpg")
                out.writeBytes(bytes)
                out
            }
            repo.setProfileAvatar(saved.absolutePath)
            eventBus.invalidate(InvalidateScopes.USER_PROFILE)
            call.respond(repo.userProfile.first().toProfileDto(allowedRoots))
        }
    }
}

private fun Route.installToolCatalogAndVercelRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/tools") {
        get("/catalog") {
            val catalog = services.toolCatalog ?: return@get call.respondNotImplemented("toolCatalog")
            call.respond(catalog.currentTools().map { it.definition.toDto() })
        }
        post("/catalog/refresh-mcp") {
            val catalog = services.toolCatalog ?: return@post call.respondNotImplemented("toolCatalog")
            val body = call.receive<IdListDto>()
            catalog.refreshMCP(body.ids)
            eventBus.invalidate(InvalidateScopes.TOOL_CATALOG)
            call.respond(catalog.currentTools().map { it.definition.toDto() })
        }
        post("/vercel/search") {
            val gw = services.vercelGateway ?: return@post call.respondNotImplemented("vercelGateway")
            val body = call.receive<VercelGatewayRequestDto>()
            call.respond(gw.search(body.query.orEmpty()).toDto())
        }
        post("/vercel/fetch") {
            val gw = services.vercelGateway ?: return@post call.respondNotImplemented("vercelGateway")
            val body = call.receive<VercelGatewayRequestDto>()
            call.respond(gw.fetch(body.url.orEmpty()).toDto())
        }
    }
}

private fun Route.installWorkspaceInspectRoutes(services: MioServerServices) {
    get("/sessions/{id}/permission-env") {
        val src = services.permissionEnvironments ?: return@get call.respondNotImplemented("permissionEnvironments")
        val id = call.requirePathParam("id") ?: return@get
        call.respond(src.get(id).toDto())
    }
    post("/workenvs/workspace-sources") {
        val inspector = services.workspaceSources ?: return@post call.respondNotImplemented("workspaceSources")
        val body = call.receive<WorkspaceSourcesRequestDto>()
        val snap = inspector.inspect(body.sessionId, body.config)
        if (snap == null) {
            call.respond(WorkspaceSourcesResponseDto(available = false))
        } else {
            call.respond(
                WorkspaceSourcesResponseDto(
                    available = true,
                    instructions = snap.instructions.map { (p, enabled) -> WorkspaceInstructionEntryDto(p, enabled) },
                    skills = snap.skills,
                    notices = snap.notices.map { WorkspaceNoticeDto(it.path, it.reason.name) },
                ),
            )
        }
    }
}

private fun Route.installMcpRuntimeRoutes(services: MioServerServices, eventBus: ServerEventBus) {
    route("/mcp-runtime") {
        get("/snapshot") {
            val reg = services.mcpToolRegistry ?: return@get call.respondNotImplemented("mcpToolRegistry")
            call.respond(reg.snapshotDto())
        }
        post("/list-tools") {
            val reg = services.mcpToolRegistry ?: return@post call.respondNotImplemented("mcpToolRegistry")
            val body = call.receive<McpServerActionDto>()
            try {
                val tools = reg.listTools(body.server).map { it.definition.toDto() }
                eventBus.invalidate(InvalidateScopes.MCP_RUNTIME, body.server.id)
                eventBus.invalidate(InvalidateScopes.TOOL_CATALOG)
                call.respond(tools)
            } catch (e: Throwable) {
                eventBus.invalidate(InvalidateScopes.MCP_RUNTIME, body.server.id)
                call.respondError(HttpStatusCode.BadGateway, ApiErrorCodes.INTERNAL_ERROR, e.message ?: "MCP listTools failed")
            }
        }
        post("/check") {
            val reg = services.mcpToolRegistry ?: return@post call.respondNotImplemented("mcpToolRegistry")
            val body = call.receive<McpServerActionDto>()
            reg.check(body.server)
            eventBus.invalidate(InvalidateScopes.MCP_RUNTIME, body.server.id)
            call.respond(reg.snapshotDto())
        }
        post("/invalidate/{serverId}") {
            val reg = services.mcpToolRegistry ?: return@post call.respondNotImplemented("mcpToolRegistry")
            val serverId = call.requirePathParam("serverId") ?: return@post
            reg.invalidate(serverId)
            eventBus.invalidate(InvalidateScopes.MCP_RUNTIME, serverId)
            eventBus.invalidate(InvalidateScopes.TOOL_CATALOG)
            call.respond(BoolResponseDto(true))
        }
        post("/read-resource") {
            val reg = services.mcpToolRegistry ?: return@post call.respondNotImplemented("mcpToolRegistry")
            val body = call.receive<McpReadResourceDto>()
            try {
                call.respond(reg.readResource(body.server, body.uri).toDto())
            } catch (e: Throwable) {
                call.respondError(HttpStatusCode.BadGateway, ApiErrorCodes.INTERNAL_ERROR, e.message ?: "MCP readResource failed")
            }
        }
        post("/call-app-tool") {
            val reg = services.mcpToolRegistry ?: return@post call.respondNotImplemented("mcpToolRegistry")
            val body = call.receive<McpCallAppToolDto>()
            try {
                call.respond(McpCallAppToolResponseDto(reg.callAppTool(body.server, body.name, body.arguments)))
            } catch (e: Throwable) {
                call.respondError(HttpStatusCode.BadGateway, ApiErrorCodes.INTERNAL_ERROR, e.message ?: "MCP callAppTool failed")
            }
        }
        route("/oauth") {
            get("/state") {
                val oauth = services.mcpOAuth ?: return@get call.respondNotImplemented("mcpOAuth")
                call.respond(McpOAuthStateDto(oauth.authorizedServerIds.value))
            }
            post("/start") {
                val oauth = services.mcpOAuth ?: return@post call.respondNotImplemented("mcpOAuth")
                val body = call.receive<McpOAuthStartRequestDto>()
                try {
                    val url = oauth.startAuthorization(body.server, body.wwwAuthenticate)
                    call.respond(McpOAuthStartResponseDto(url))
                } catch (e: Throwable) {
                    call.respondError(HttpStatusCode.BadRequest, ApiErrorCodes.BAD_REQUEST, e.message ?: "OAuth start failed")
                }
            }
            post("/callback") {
                val oauth = services.mcpOAuth ?: return@post call.respondNotImplemented("mcpOAuth")
                val body = call.receive<McpOAuthCallbackRequestDto>()
                val captured = CompletableDeferred<McpOAuthResult>()
                val collector = call.launch(start = CoroutineStart.UNDISPATCHED) {
                    // best-effort: OAuth 回调未立即产生结果时会被下方 collector.cancel() 主动取消
                    runCatching { oauth.results.first() }.onSuccess { captured.complete(it) }
                }
                val handled = oauth.handleCallback(body.uri)
                val result = if (handled) withTimeoutOrNull(200L) { captured.await() } else null
                collector.cancel()
                if (handled) eventBus.invalidate(InvalidateScopes.MCP_RUNTIME)
                call.respond(
                    when (result) {
                        is McpOAuthResult.Success -> McpOAuthCallbackResponseDto(
                            handled = true,
                            serverId = result.serverId,
                            success = true,
                        )
                        is McpOAuthResult.Failed -> McpOAuthCallbackResponseDto(
                            handled = true,
                            serverId = result.serverId,
                            success = false,
                            errorMessage = result.message,
                        )
                        null -> McpOAuthCallbackResponseDto(handled = handled)
                    },
                )
            }
            delete("/{serverId}") {
                val oauth = services.mcpOAuth ?: return@delete call.respondNotImplemented("mcpOAuth")
                val serverId = call.requirePathParam("serverId") ?: return@delete
                oauth.clearToken(serverId)
                eventBus.invalidate(InvalidateScopes.MCP_RUNTIME, serverId)
                call.respond(BoolResponseDto(true))
            }
        }
    }
}

private fun BackgroundJobSnapshot.toDto(): BackgroundJobSnapshotDto = BackgroundJobSnapshotDto(
    id = id,
    envId = envId,
    command = command,
    state = state,
    startedAt = startedAt,
    finishedAt = finishedAt,
    exit = exit,
    error = error,
    kind = kind.name,
    title = title,
    sessionId = sessionId,
    summary = summary,
    artifacts = artifacts.map { JobArtifactDto(it.kind, it.uri, it.label) },
    cancelAction = cancelAction.name,
)

private fun ActiveBackgroundRun.toDto(): ActiveBackgroundRunDto = ActiveBackgroundRunDto(
    runId = runId,
    sessionId = sessionId,
    title = title,
    startedAt = startedAt,
)

private suspend fun com.mine.mio.core.model.UserProfile.toProfileDto(allowedRoots: List<File>): UserProfileDto =
    withContext(Dispatchers.IO) {
        val file = avatar.takeIf { it.isNotBlank() }?.let { raw ->
            (resolveContainedAssetFile(raw, allowedRoots) as? AvatarPathCheck.Allowed)?.file
        }
        val exists = file != null && file.isFile
        val version = if (exists) "${file.name}:${file.lastModified()}:${file.length()}" else ""
        UserProfileDto(
            name = name,
            persona = persona,
            avatarVersion = version,
            hasAvatar = exists,
        )
    }

private fun ToolDefinition.toDto(): ToolDefinitionDto = ToolDefinitionDto(
    name = name,
    description = description,
    inputSchema = inputSchema,
    source = source.name,
    group = group,
    approval = approval.name,
    access = access.name,
    executionMode = executionMode.name,
    timeoutMs = timeoutMs,
    mcpUi = mcpUi,
    requiresInteractionHost = requiresInteractionHost,
    hiddenFromModelCatalog = hiddenFromModelCatalog,
)

private fun VercelGatewayResult.toDto(): VercelGatewayResponseDto = when (this) {
    is VercelGatewayResult.Success -> VercelGatewayResponseDto(ok = true, text = text, sourceUrls = sourceUrls)
    is VercelGatewayResult.Failure -> VercelGatewayResponseDto(ok = false, failure = name)
}

private fun PermissionEnvironment.toDto(): PermissionEnvironmentDto = PermissionEnvironmentDto(
    workspaceId = workspaceId,
    storage = storage.name,
    externalPath = externalPath,
    nativeShell = nativeShell,
    bindingId = bindingId,
    workspacePath = workspacePath,
)

private fun McpServerStatus.toDto(): McpServerStatusDto = McpServerStatusDto(
    protocolVersion = protocolVersion,
    mode = mode?.name,
    serverName = serverName,
    supportsTasks = supportsTasks,
    authRequired = authRequired,
    authChallenge = authChallenge,
    errorMessage = errorMessage,
)

private fun McpAppResource.toDto(): McpAppResourceDto = McpAppResourceDto(
    uri = uri,
    html = html,
    mimeType = mimeType,
    connectDomains = connectDomains,
    resourceDomains = resourceDomains,
)

private fun com.mine.mio.core.domain.tool.McpToolRegistry.snapshotDto(): McpRuntimeSnapshotDto =
    McpRuntimeSnapshotDto(
        connectionStates = connectionStates.value.mapValues { it.value.name },
        serverStatuses = serverStatuses.value.mapValues { it.value.toDto() },
        cachedToolCounts = cachedToolCounts(),
        cachedTools = cachedTools().map { it.definition.toDto() },
    )

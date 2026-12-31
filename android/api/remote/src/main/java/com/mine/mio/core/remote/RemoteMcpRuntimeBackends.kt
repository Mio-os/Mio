package com.mine.mio.core.remote

import com.mine.mio.core.domain.coroutines.runSuspendCatching

import com.mine.mio.core.domain.tool.McpAppResource
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpOAuthResult
import com.mine.mio.core.domain.tool.McpProtocolMode
import com.mine.mio.core.domain.tool.McpServerStatus
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.McpPromptInfo
import com.mine.mio.core.model.McpPromptResult
import com.mine.mio.core.model.McpReadSkillFileResult
import com.mine.mio.core.model.McpResourceInfo
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpSkillListPage
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.McpAppResourceDto
import com.mine.mio.core.server.api.McpCallAppToolDto
import com.mine.mio.core.server.api.McpCallAppToolResponseDto
import com.mine.mio.core.server.api.McpGetPromptRequestDto
import com.mine.mio.core.server.api.McpListSkillsRequestDto
import com.mine.mio.core.server.api.McpOAuthCallbackRequestDto
import com.mine.mio.core.server.api.McpOAuthCallbackResponseDto
import com.mine.mio.core.server.api.McpOAuthStartRequestDto
import com.mine.mio.core.server.api.McpOAuthStartResponseDto
import com.mine.mio.core.server.api.McpOAuthStateDto
import com.mine.mio.core.server.api.McpReadResourceDto
import com.mine.mio.core.server.api.McpReadSkillFileRequestDto
import com.mine.mio.core.server.api.McpRuntimeSnapshotDto
import com.mine.mio.core.server.api.McpServerActionDto
import com.mine.mio.core.server.api.McpServerStatusDto
import com.mine.mio.core.server.api.ToolDefinitionDto
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal class RemoteMcpToolRegistry(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val scope: CoroutineScope,
) : McpToolRegistry {
    private val latestCounts = AtomicReference<Map<String, Int>>(emptyMap())
    private val latestTools = AtomicReference<List<Tool>>(emptyList())

    internal val snapshotFlow: RemoteCachedFlow<McpRuntimeSnapshotDto> =
        remoteObservedFlow(stream, InvalidateScopes.MCP_RUNTIME, InvalidateScopes.MCP) {
            client.get<McpRuntimeSnapshotDto>("/mcp-runtime/snapshot").also { applyMeta(it) }
        }

    override val connectionStates: StateFlow<Map<String, McpConnectionState>> = snapshotFlow
        .map { snap ->
            snap.connectionStates.mapValues { (_, v) ->
                McpConnectionState.entries.firstOrNull { it.name == v } ?: McpConnectionState.Idle
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    override val serverStatuses: StateFlow<Map<String, McpServerStatus>> = snapshotFlow
        .map { snap -> snap.serverStatuses.mapValues { (_, v) -> v.toDomain() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    override suspend fun listTools(server: McpServer): List<Tool> {
        return try {
            val dtos = client.post<McpServerActionDto, List<ToolDefinitionDto>>(
                "/mcp-runtime/list-tools",
                McpServerActionDto(server),
            )
            snapshotFlow.refreshNow()
            dtos.map { RemoteMetadataTool(it.toDomain()) }
        } catch (e: Throwable) {
            snapshotFlow.refreshNow()
            throw e
        }
    }

    override fun cachedTools(): List<Tool> = latestTools.get()

    override fun cachedToolCounts(): Map<String, Int> = latestCounts.get()

    override suspend fun check(server: McpServer) {
        runSuspendCatching {
            val snap = client.post<McpServerActionDto, McpRuntimeSnapshotDto>(
                "/mcp-runtime/check",
                McpServerActionDto(server),
            )
            applyMeta(snap)
            snapshotFlow.refreshNow()
        }
    }

    override fun invalidate(serverId: String) {
        scope.launch {
            runSuspendCatching { client.postEmpty<BoolResponseDto>("/mcp-runtime/invalidate/${enc(serverId)}") }
            snapshotFlow.refreshNow()
        }
    }

    override suspend fun readResource(server: McpServer, uri: String): McpAppResource {
        val dto = client.post<McpReadResourceDto, McpAppResourceDto>(
            "/mcp-runtime/read-resource",
            McpReadResourceDto(server, uri),
        )
        return McpAppResource(
            uri = dto.uri,
            html = dto.html,
            mimeType = dto.mimeType,
            connectDomains = dto.connectDomains,
            resourceDomains = dto.resourceDomains,
        )
    }

    override suspend fun callAppTool(server: McpServer, name: String, arguments: JsonObject): JsonElement =
        client.post<McpCallAppToolDto, McpCallAppToolResponseDto>(
            "/mcp-runtime/call-app-tool",
            McpCallAppToolDto(server, name, arguments),
        ).result

    override suspend fun listPrompts(server: McpServer): List<McpPromptInfo> =
        client.post("/mcp-runtime/list-prompts", McpServerActionDto(server))

    override suspend fun getPrompt(
        server: McpServer,
        name: String,
        arguments: Map<String, String>,
    ): McpPromptResult =
        client.post("/mcp-runtime/get-prompt", McpGetPromptRequestDto(server, name, arguments))

    override suspend fun listResources(server: McpServer): List<McpResourceInfo> =
        client.post("/mcp-runtime/list-resources", McpServerActionDto(server))

    override suspend fun listSkills(server: McpServer, cursor: String?): McpSkillListPage =
        client.post("/mcp-runtime/list-skills", McpListSkillsRequestDto(server, cursor))

    override suspend fun readSkillFile(
        server: McpServer,
        uri: String,
        expectedSha256: String?,
    ): McpReadSkillFileResult =
        client.post("/mcp-runtime/read-skill-file", McpReadSkillFileRequestDto(server, uri, expectedSha256))

    private fun applyMeta(snap: McpRuntimeSnapshotDto) {
        latestCounts.set(snap.cachedToolCounts)
        latestTools.set(snap.cachedTools.map { RemoteMetadataTool(it.toDomain()) })
    }
}

internal class RemoteMcpOAuthCoordinator(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    scope: CoroutineScope,
) : McpOAuthCoordinator {
    internal val stateFlow: RemoteCachedFlow<Set<String>> =
        remoteObservedFlow(stream, InvalidateScopes.MCP_RUNTIME, InvalidateScopes.TOOLS) {
            client.get<McpOAuthStateDto>("/mcp-runtime/oauth/state").authorizedServerIds
        }

    override val authorizedServerIds: StateFlow<Set<String>> =
        stateFlow.stateIn(scope, SharingStarted.Eagerly, emptySet())

    private val _results = MutableSharedFlow<McpOAuthResult>(extraBufferCapacity = 8)
    override val results: SharedFlow<McpOAuthResult> = _results.asSharedFlow()

    override suspend fun startAuthorization(server: McpServer, wwwAuthenticate: String?): String =
        client.post<McpOAuthStartRequestDto, McpOAuthStartResponseDto>(
            "/mcp-runtime/oauth/start",
            McpOAuthStartRequestDto(server, wwwAuthenticate),
        ).authorizeUrl

    override suspend fun handleCallback(uri: String): Boolean {
        val resp = client.post<McpOAuthCallbackRequestDto, McpOAuthCallbackResponseDto>(
            "/mcp-runtime/oauth/callback",
            McpOAuthCallbackRequestDto(uri),
        )
        val serverId = resp.serverId
        if (!serverId.isNullOrBlank()) {
            if (resp.success) {
                _results.tryEmit(McpOAuthResult.Success(serverId))
            } else {
                _results.tryEmit(McpOAuthResult.Failed(serverId, resp.errorMessage ?: "OAuth 授权失败"))
            }
        }
        if (resp.handled) stateFlow.refreshNow()
        return resp.handled
    }

    override suspend fun validAccessToken(serverId: String): String? = null

    override suspend fun refreshAccessToken(serverId: String): String? = null

    override suspend fun clearToken(serverId: String) {
        client.delete<BoolResponseDto>("/mcp-runtime/oauth/${enc(serverId)}")
        stateFlow.refreshNow()
    }
}

private fun McpServerStatusDto.toDomain(): McpServerStatus = McpServerStatus(
    protocolVersion = protocolVersion,
    mode = mode?.let { m -> McpProtocolMode.entries.firstOrNull { it.name == m } },
    serverName = serverName,
    supportsTasks = supportsTasks,
    authRequired = authRequired,
    authChallenge = authChallenge,
    errorMessage = errorMessage,
)

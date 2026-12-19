package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpOAuthResult
import com.mine.mio.core.domain.tool.McpOAuthToken
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap

// MCP OAuth 2.1 协调器实现：管理 PKCE 待回跳表、令牌持久化（经 ToolSettingsRepository 加密落盘）与过期刷新。
class McpOAuthCoordinatorImpl(
    private val http: OkHttpClient,
    private val settings: ToolSettingsRepository,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val serverUrlForId: suspend (String) -> String? = { null },
) : McpOAuthCoordinator {

    private data class PendingAuth(
        val serverId: String,
        val serverUrl: String,
        val tokenEndpoint: String,
        val clientId: String,
        val codeVerifier: String,
        val resource: String,
        val createdAtMs: Long = System.currentTimeMillis(),
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val pendingByState = ConcurrentHashMap<String, PendingAuth>()
    private val configuredServerUrls = ConcurrentHashMap<String, String>()
    private val _authorizedServerIds = MutableStateFlow<Set<String>>(emptySet())
    override val authorizedServerIds: StateFlow<Set<String>> = _authorizedServerIds.asStateFlow()

    private val _results = MutableSharedFlow<McpOAuthResult>(extraBufferCapacity = 8)
    override val results: SharedFlow<McpOAuthResult> = _results.asSharedFlow()

    init {
        scope.launch {
            settings.mcpOAuthTokens.collect { tokens ->
                _authorizedServerIds.value = tokens.keys
            }
        }
    }

    override suspend fun startAuthorization(server: McpServer, wwwAuthenticate: String?): String {
        val url = server.url.trim()
        require(url.toHttpUrlOrNull() != null) { "请先填写合法的服务器地址" }
        configuredServerUrls[server.id] = url
        val meta = McpOAuthFlow.discoverMetadata(http, json, url, wwwAuthenticate)
        val regEndpoint = meta.registrationEndpoint
            ?: error("该服务器未开放动态注册端点，请在请求头手动填写 Authorization")
        val clientId = McpOAuthFlow.registerClient(http, json, regEndpoint, serverUrl = url)
        val pkce = McpOAuthFlow.generatePkce()
        pruneExpiredPending()
        pendingByState[pkce.state] = PendingAuth(
            serverId = server.id,
            serverUrl = url,
            tokenEndpoint = meta.tokenEndpoint,
            clientId = clientId,
            codeVerifier = pkce.verifier,
            resource = meta.resource,
        )
        return McpOAuthFlow.buildAuthorizeUrl(meta, clientId, pkce)
    }

    override suspend fun handleCallback(uri: String): Boolean {
        val parsed = runSuspendCatching { URI.create(uri) }.getOrNull() ?: return false
        if (parsed.scheme != McpOAuthCoordinator.CALLBACK_SCHEME ||
            parsed.host != McpOAuthCoordinator.CALLBACK_HOST
        ) return false

        val query = parseQuery(parsed.rawQuery.orEmpty())
        val state = query["state"] ?: return true
        val pending = pendingByState.remove(state) ?: return true

        val error = query["error"]
        if (!error.isNullOrBlank()) {
            val desc = query["error_description"]?.takeIf { it.isNotBlank() } ?: error
            _results.tryEmit(McpOAuthResult.Failed(pending.serverId, "授权被拒绝：$desc"))
            return true
        }
        val code = query["code"]
        if (code.isNullOrBlank()) {
            _results.tryEmit(McpOAuthResult.Failed(pending.serverId, "回调缺少授权码 code"))
            return true
        }
        runSuspendCatching {
            val token = McpOAuthFlow.exchangeCode(
                http = http,
                json = json,
                tokenEndpoint = pending.tokenEndpoint,
                clientId = pending.clientId,
                code = code,
                codeVerifier = pending.codeVerifier,
                resource = pending.resource,
                serverUrl = pending.serverUrl,
            )
            saveToken(pending.serverId, token)
        }.onSuccess {
            _results.tryEmit(McpOAuthResult.Success(pending.serverId))
        }.onFailure { e ->
            _results.tryEmit(McpOAuthResult.Failed(pending.serverId, e.message ?: "换取令牌失败"))
        }
        return true
    }

    override suspend fun validAccessToken(serverId: String): String? {
        val token = loadToken(serverId) ?: return null
        val exp = token.expiresAtMs
        if (exp != null && exp - System.currentTimeMillis() <= REFRESH_MARGIN_MS) {
            return refreshAccessToken(serverId) ?: token.accessToken
        }
        return token.accessToken
    }

    override suspend fun refreshAccessToken(serverId: String): String? {
        val token = loadToken(serverId) ?: return null
        if (token.refreshToken.isNullOrBlank() || token.tokenEndpoint.isBlank()) return null
        val configuredUrl = runSuspendCatching { serverUrlForId(serverId) }
            .onFailure { MineLog.w(TAG, "解析 MCP 服务器地址失败：serverId=$serverId", it) }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: configuredServerUrls[serverId]
        return runSuspendCatching {
            val fresh = McpOAuthFlow.refreshToken(http, json, token, serverUrl = configuredUrl)
            saveToken(serverId, fresh)
            fresh.accessToken
        }.onFailure { err ->
            MineLog.w(TAG, "刷新 MCP OAuth 令牌失败：serverId=$serverId", err)
        }.getOrNull()
    }

    override suspend fun clearToken(serverId: String) {
        configuredServerUrls.remove(serverId)
        settings.setMcpOAuthToken(serverId, null)
    }

    private suspend fun loadToken(serverId: String): McpOAuthToken? {
        val raw = settings.mcpOAuthTokens.first()[serverId] ?: return null
        return runSuspendCatching { json.decodeFromString<McpOAuthToken>(raw) }.getOrNull()
    }

    private suspend fun saveToken(serverId: String, token: McpOAuthToken) {
        settings.setMcpOAuthToken(serverId, json.encodeToString(token))
    }

    private fun pruneExpiredPending() {
        val cutoff = System.currentTimeMillis() - PENDING_TTL_MS
        pendingByState.entries.removeIf { it.value.createdAtMs < cutoff }
    }

    private fun parseQuery(raw: String): Map<String, String> =
        raw.split('&')
            .filter { it.isNotBlank() }
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val k = URLDecoder.decode(part.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(part.substring(idx + 1), "UTF-8")
                k to v
            }
            .toMap()

    private companion object {
        const val TAG = "McpOAuthCoordinator"
        const val REFRESH_MARGIN_MS = 60_000L
        const val PENDING_TTL_MS = 10 * 60_000L
    }
}

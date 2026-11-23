package com.mine.mio.core.domain.tool

import com.mine.mio.core.model.McpServer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

// MCP OAuth 2.1 持久化令牌（经 ApiKeyCipher 加密存 ToolSettingsDataStore，不改 Room schema）。
@Serializable
data class McpOAuthToken(
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresAtMs: Long? = null,
    val tokenEndpoint: String = "",
    val clientId: String = "",
    val scope: String? = null,
    val resource: String? = null,
)

// OAuth 回调结算结果（供详情页即时刷新连接状态或展示错误）。
sealed interface McpOAuthResult {
    val serverId: String

    data class Success(override val serverId: String) : McpOAuthResult
    data class Failed(override val serverId: String, val message: String) : McpOAuthResult
}

// MCP OAuth 2.1 协调器：发现授权元数据（RFC 9728 / 8414）、动态注册（RFC 7591）、PKCE 发起与回调换票。
interface McpOAuthCoordinator {
    val authorizedServerIds: StateFlow<Set<String>>
    val results: SharedFlow<McpOAuthResult>

    // 为目标 MCP 服务器准备授权并生成浏览器授权 URL（含 PKCE S256 + state + resource）。
    suspend fun startAuthorization(server: McpServer, wwwAuthenticate: String? = null): String

    // 处理 Android 深链回调（mio://mcp-oauth/callback?code=...&state=...）；命中回调返回 true。
    suspend fun handleCallback(uri: String): Boolean

    // 读取有效 access_token（临近过期自动刷新；无令牌返 null）。
    suspend fun validAccessToken(serverId: String): String?

    // 收到 401 后主动强制刷新令牌（刷新成功返新 token，否则 null）。
    suspend fun refreshAccessToken(serverId: String): String?

    // 清除该服务器的 OAuth 令牌（登出或删除服务器时调用）。
    suspend fun clearToken(serverId: String)

    companion object {
        const val CALLBACK_SCHEME = "mio"
        const val CALLBACK_HOST = "mcp-oauth"
        const val CALLBACK_PATH = "/callback"
        const val REDIRECT_URI = "$CALLBACK_SCHEME://$CALLBACK_HOST$CALLBACK_PATH"

        // 空实现（供不涉及 OAuth 的 JVM 单测或无头环境使用）。
        val Noop: McpOAuthCoordinator = object : McpOAuthCoordinator {
            override val authorizedServerIds: StateFlow<Set<String>> = MutableStateFlow(emptySet())
            override val results: SharedFlow<McpOAuthResult> = MutableSharedFlow()
            override suspend fun startAuthorization(server: McpServer, wwwAuthenticate: String?): String =
                error("OAuth 未装配")
            override suspend fun handleCallback(uri: String): Boolean = false
            override suspend fun validAccessToken(serverId: String): String? = null
            override suspend fun refreshAccessToken(serverId: String): String? = null
            override suspend fun clearToken(serverId: String) = Unit
        }
    }
}

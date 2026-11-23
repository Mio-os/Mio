package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpOAuthToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

internal data class McpAuthMetadata(
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val registrationEndpoint: String? = null,
    val resource: String,
    val scopes: List<String> = emptyList(),
)

internal data class PkcePair(
    val verifier: String,
    val challenge: String,
    val state: String,
)

// MCP OAuth 2.1 网络原语：RFC 9728 受保护资源发现 → RFC 8414/OIDC 授权服务器发现 → RFC 7591 动态注册 → PKCE S256 换票/刷新。
internal object McpOAuthFlow {
    private const val OAUTH_TIMEOUT_MS = 20_000L
    private val random = SecureRandom()

    fun generatePkce(): PkcePair {
        val verifier = randomBase64Url(32)
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        return PkcePair(verifier = verifier, challenge = challenge, state = randomBase64Url(24))
    }

    // 解析 WWW-Authenticate 中的 resource_metadata / scope 参数。
    fun parseWwwAuthenticate(header: String?): Pair<String?, String?> {
        if (header.isNullOrBlank()) return null to null
        val resourceMeta = Regex("""resource_metadata\s*=\s*"([^"]+)"""").find(header)?.groupValues?.get(1)
        val scope = Regex("""scope\s*=\s*"([^"]+)"""").find(header)?.groupValues?.get(1)
        return resourceMeta to scope
    }

    // 发现授权端点与 token 端点：先查受保护资源元数据（RFC 9728），再查授权服务器元数据（RFC 8414 / OIDC）。
    suspend fun discoverMetadata(
        http: OkHttpClient,
        json: Json,
        serverUrl: String,
        wwwAuthenticate: String? = null,
    ): McpAuthMetadata = withContext(Dispatchers.IO) {
        val parsed = serverUrl.toHttpUrlOrNull() ?: error("无效的 MCP 服务器地址：$serverUrl")
        val origin = "${parsed.scheme}://${parsed.host}${if (parsed.port != defaultPort(parsed.scheme)) ":${parsed.port}" else ""}"
        val (hintMetaUrl, hintScope) = parseWwwAuthenticate(wwwAuthenticate)

        val prmCandidates = buildList {
            if (!hintMetaUrl.isNullOrBlank()) add(hintMetaUrl)
            val path = parsed.encodedPath.trimEnd('/')
            if (path.isNotEmpty() && path != "/") add("$origin/.well-known/oauth-protected-resource$path")
            add("$origin/.well-known/oauth-protected-resource")
        }.distinct()

        val prm = prmCandidates.firstNotNullOfOrNull { fetchJsonOrNull(http, json, it) }
        val authServer = prm?.get("authorization_servers")?.arr()?.firstOrNull()?.str() ?: origin
        val resource = prm?.get("resource")?.str() ?: serverUrl
        val scopes = hintScope?.split(' ')?.filter { it.isNotBlank() }
            ?: prm?.get("scopes_supported")?.arr()?.mapNotNull { it.str() }.orEmpty()

        val asMeta = discoverAuthServer(http, json, authServer)
            ?: error("未能发现该 MCP 服务器的 OAuth 授权配置（$authServer）")
        val authEndpoint = asMeta["authorization_endpoint"]?.str()
            ?: error("授权服务器元数据缺少 authorization_endpoint")
        val tokenEndpoint = asMeta["token_endpoint"]?.str()
            ?: error("授权服务器元数据缺少 token_endpoint")

        McpAuthMetadata(
            authorizationEndpoint = authEndpoint,
            tokenEndpoint = tokenEndpoint,
            registrationEndpoint = asMeta["registration_endpoint"]?.str(),
            resource = resource,
            scopes = scopes,
        )
    }

    // 动态客户端注册（RFC 7591）：公共客户端（PKCE，无 client_secret），回调 URI 固定为 mio://mcp-oauth/callback。
    suspend fun registerClient(http: OkHttpClient, json: Json, registrationEndpoint: String): String =
        withContext(Dispatchers.IO) {
            val payload = buildJsonObject {
                put("client_name", McpJsonRpc.CLIENT_NAME)
                put("redirect_uris", buildJsonArray { add(McpOAuthCoordinator.REDIRECT_URI) })
                put("grant_types", buildJsonArray { add("authorization_code"); add("refresh_token") })
                put("response_types", buildJsonArray { add("code") })
                put("token_endpoint_auth_method", "none")
            }.toString()
            val req = Request.Builder().url(registrationEndpoint)
                .header("Content-Type", JSON_MEDIA)
                .header("Accept", JSON_MEDIA)
                .post(payload.toRequestBody(JSON_MEDIA.toMediaType()))
                .build()
            val obj = executeJson(http, json, req)
            obj["client_id"]?.str()?.takeIf { it.isNotBlank() }
                ?: error("动态客户端注册未返回 client_id")
        }

    fun buildAuthorizeUrl(meta: McpAuthMetadata, clientId: String, pkce: PkcePair): String {
        val base = meta.authorizationEndpoint.toHttpUrlOrNull()
            ?: error("无效的 authorization_endpoint：${meta.authorizationEndpoint}")
        return base.newBuilder()
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", clientId)
            .addQueryParameter("redirect_uri", McpOAuthCoordinator.REDIRECT_URI)
            .addQueryParameter("code_challenge", pkce.challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("state", pkce.state)
            .addQueryParameter("resource", meta.resource)
            .apply {
                if (meta.scopes.isNotEmpty()) addQueryParameter("scope", meta.scopes.joinToString(" "))
            }
            .build()
            .toString()
    }

    suspend fun exchangeCode(
        http: OkHttpClient,
        json: Json,
        tokenEndpoint: String,
        clientId: String,
        code: String,
        codeVerifier: String,
        resource: String,
    ): McpOAuthToken = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("client_id", clientId)
            .add("code", code)
            .add("redirect_uri", McpOAuthCoordinator.REDIRECT_URI)
            .add("code_verifier", codeVerifier)
            .add("resource", resource)
            .build()
        val req = Request.Builder().url(tokenEndpoint)
            .header("Accept", JSON_MEDIA)
            .post(form)
            .build()
        parseToken(executeJson(http, json, req), tokenEndpoint, clientId, resource)
    }

    suspend fun refreshToken(
        http: OkHttpClient,
        json: Json,
        token: McpOAuthToken,
    ): McpOAuthToken = withContext(Dispatchers.IO) {
        val rt = token.refreshToken?.takeIf { it.isNotBlank() } ?: error("缺少 refresh_token")
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("client_id", token.clientId)
            .add("refresh_token", rt)
            .apply {
                token.resource?.takeIf { it.isNotBlank() }?.let { add("resource", it) }
            }
            .build()
        val req = Request.Builder().url(token.tokenEndpoint)
            .header("Accept", JSON_MEDIA)
            .post(form)
            .build()
        val fresh = parseToken(executeJson(http, json, req), token.tokenEndpoint, token.clientId, token.resource)
        if (fresh.refreshToken.isNullOrBlank()) fresh.copy(refreshToken = rt) else fresh
    }

    private suspend fun discoverAuthServer(http: OkHttpClient, json: Json, issuerUrl: String): JsonObject? {
        val parsed = issuerUrl.toHttpUrlOrNull() ?: return null
        val origin = "${parsed.scheme}://${parsed.host}${if (parsed.port != defaultPort(parsed.scheme)) ":${parsed.port}" else ""}"
        val path = parsed.encodedPath.trimEnd('/')
        val candidates = buildList {
            if (path.isNotEmpty() && path != "/") {
                add("$origin/.well-known/oauth-authorization-server$path")
                add("$origin/.well-known/openid-configuration$path")
                add("$origin$path/.well-known/openid-configuration")
            }
            add("$origin/.well-known/oauth-authorization-server")
            add("$origin/.well-known/openid-configuration")
        }.distinct()
        return candidates.firstNotNullOfOrNull { fetchJsonOrNull(http, json, it) }
    }

    private suspend fun fetchJsonOrNull(http: OkHttpClient, json: Json, url: String): JsonObject? =
        runCatching {
            val req = Request.Builder().url(url).header("Accept", JSON_MEDIA).get().build()
            executeJson(http, json, req)
        }.getOrNull()

    private suspend fun executeJson(http: OkHttpClient, json: Json, req: Request): JsonObject {
        val call = http.newCall(req)
        call.timeout().timeout(OAUTH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        call.awaitResponse().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val err = runCatching { json.parseToJsonElement(body).obj() }.getOrNull()
                val detail = err?.get("error_description")?.str() ?: err?.get("error")?.str() ?: body.take(180)
                error("OAuth HTTP ${resp.code}: $detail")
            }
            return json.parseToJsonElement(body).obj() ?: error("OAuth 响应不是 JSON 对象")
        }
    }

    private fun parseToken(obj: JsonObject, tokenEndpoint: String, clientId: String, resource: String? = null): McpOAuthToken {
        val access = obj["access_token"]?.str()?.takeIf { it.isNotBlank() }
            ?: error("OAuth 响应缺少 access_token")
        val expiresInSec = obj["expires_in"]?.num()
        val expiresAt = expiresInSec?.let { System.currentTimeMillis() + it * 1000L }
        return McpOAuthToken(
            accessToken = access,
            refreshToken = obj["refresh_token"]?.str()?.takeIf { it.isNotBlank() },
            expiresAtMs = expiresAt,
            tokenEndpoint = tokenEndpoint,
            clientId = clientId,
            scope = obj["scope"]?.str(),
            resource = resource?.takeIf { it.isNotBlank() },
        )
    }

    private fun defaultPort(scheme: String): Int = if (scheme == "https") 443 else 80

    private fun randomBase64Url(bytes: Int): String {
        val buf = ByteArray(bytes)
        random.nextBytes(buf)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf)
    }
}

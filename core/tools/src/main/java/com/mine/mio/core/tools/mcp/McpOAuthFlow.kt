package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpOAuthToken
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.tools.local.webgrab.WebGrabSsrfGuard
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Dns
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
    private const val TAG = "McpOAuthFlow"
    private const val OAUTH_TIMEOUT_MS = 20_000L
    internal const val MAX_OAUTH_JSON_BYTES = 1024 * 1024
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
        validateOAuthUrl(serverUrl, serverUrl)
        val origin = "${parsed.scheme}://${parsed.host}${if (parsed.port != defaultPort(parsed.scheme)) ":${parsed.port}" else ""}"
        val (hintMetaUrl, hintScope) = parseWwwAuthenticate(wwwAuthenticate)
        if (!hintMetaUrl.isNullOrBlank()) {
            validateOAuthUrl(hintMetaUrl, serverUrl)
        }

        val prmCandidates = buildList {
            if (!hintMetaUrl.isNullOrBlank()) add(hintMetaUrl)
            val path = parsed.encodedPath.trimEnd('/')
            if (path.isNotEmpty() && path != "/") add("$origin/.well-known/oauth-protected-resource$path")
            add("$origin/.well-known/oauth-protected-resource")
        }.distinct()

        val prm = prmCandidates.firstNotNullOfOrNull { fetchJsonOrNull(http, json, it, serverUrl) }
        val authServer = prm?.get("authorization_servers")?.arr()?.firstOrNull()?.str() ?: origin
        validateOAuthUrl(authServer, serverUrl)
        val resource = prm?.get("resource")?.str() ?: serverUrl
        val scopes = hintScope?.split(' ')?.filter { it.isNotBlank() }
            ?: prm?.get("scopes_supported")?.arr()?.mapNotNull { it.str() }.orEmpty()

        val asMeta = discoverAuthServer(http, json, authServer, serverUrl)
            ?: error("未能发现该 MCP 服务器的 OAuth 授权配置（$authServer）")
        val authEndpoint = asMeta["authorization_endpoint"]?.str()
            ?: error("授权服务器元数据缺少 authorization_endpoint")
        validateOAuthUrl(authEndpoint, serverUrl)
        val tokenEndpoint = asMeta["token_endpoint"]?.str()
            ?: error("授权服务器元数据缺少 token_endpoint")
        validateOAuthUrl(tokenEndpoint, serverUrl)
        val regEndpoint = asMeta["registration_endpoint"]?.str()?.also { validateOAuthUrl(it, serverUrl) }

        McpAuthMetadata(
            authorizationEndpoint = authEndpoint,
            tokenEndpoint = tokenEndpoint,
            registrationEndpoint = regEndpoint,
            resource = resource,
            scopes = scopes,
        )
    }

    // 动态客户端注册（RFC 7591）：公共客户端（PKCE，无 client_secret），回调 URI 固定为 mio://mcp-oauth/callback。
    suspend fun registerClient(
        http: OkHttpClient,
        json: Json,
        registrationEndpoint: String,
        serverUrl: String? = null,
    ): String = withContext(Dispatchers.IO) {
        validateOAuthUrl(registrationEndpoint, serverUrl)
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
        val obj = executeJson(http, json, req, serverUrl)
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
        serverUrl: String? = null,
    ): McpOAuthToken = withContext(Dispatchers.IO) {
        validateOAuthUrl(tokenEndpoint, serverUrl)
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
        parseToken(executeJson(http, json, req, serverUrl), tokenEndpoint, clientId, resource)
    }

    suspend fun refreshToken(
        http: OkHttpClient,
        json: Json,
        token: McpOAuthToken,
        serverUrl: String? = null,
    ): McpOAuthToken = withContext(Dispatchers.IO) {
        val rt = token.refreshToken?.takeIf { it.isNotBlank() } ?: error("缺少 refresh_token")
        validateOAuthUrl(token.tokenEndpoint, serverUrl)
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
        val fresh = parseToken(executeJson(http, json, req, serverUrl), token.tokenEndpoint, token.clientId, token.resource)
        if (fresh.refreshToken.isNullOrBlank()) fresh.copy(refreshToken = rt) else fresh
    }

    private suspend fun discoverAuthServer(
        http: OkHttpClient,
        json: Json,
        issuerUrl: String,
        allowedOriginUrl: String?,
    ): JsonObject? {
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
        return candidates.firstNotNullOfOrNull { fetchJsonOrNull(http, json, it, allowedOriginUrl) }
    }

    internal suspend fun fetchJsonOrNull(
        http: OkHttpClient,
        json: Json,
        url: String,
        allowedOriginUrl: String? = null,
    ): JsonObject? = runSuspendCatching {
        validateOAuthUrl(url, allowedOriginUrl)
        val req = Request.Builder().url(url).header("Accept", JSON_MEDIA).get().build()
        executeJson(http, json, req, allowedOriginUrl)
    }.onFailure { err ->
        MineLog.w(TAG, "OAuth 元数据请求失败：$url", err)
    }.getOrNull()

    internal fun validateOAuthUrl(candidateUrl: String, allowedOriginUrl: String?) {
        val candidate = candidateUrl.toHttpUrlOrNull() ?: error("无效的 OAuth URL：$candidateUrl")
        val host = candidate.host.trim().lowercase().trim('[', ']').trimEnd('.')
        if (host.isEmpty()) error("OAuth URL 缺少合法主机名：$candidateUrl")
        if (WebGrabSsrfGuard.isMetadataHost(host)) {
            error("SSRF 防护拦截：禁止 OAuth 访问云元数据域名「$host」")
        }
        val sameOrigin = isSameOrigin(candidate, allowedOriginUrl?.toHttpUrlOrNull())
        if (!sameOrigin && WebGrabSsrfGuard.isLocalHostName(host)) {
            error("SSRF 防护拦截：禁止 OAuth 访问跨源本地/保留域名「$host」")
        }
        val addrs = try {
            InetAddress.getAllByName(host)
        } catch (e: Throwable) {
            error("SSRF 防护拦截：OAuth 域名解析失败（$host：${e.message ?: e.javaClass.simpleName}）")
        }
        if (addrs.isEmpty()) error("SSRF 防护拦截：OAuth 域名未解析出有效地址（$host）")
        checkResolvedAddresses(host, addrs.asList(), sameOrigin)
    }

    private fun checkResolvedAddresses(host: String, addrs: List<InetAddress>, sameOrigin: Boolean) {
        for (addr in addrs) {
            if (WebGrabSsrfGuard.isAlwaysBlockedAddress(addr)) {
                error("SSRF 防护拦截：禁止 OAuth 访问链路本地/云元数据/未指定地址（$host → ${addr.hostAddress}）")
            }
            if (!sameOrigin && WebGrabSsrfGuard.isBlockedAddress(addr)) {
                error("SSRF 防护拦截：禁止 OAuth 访问跨源内网/回环地址（$host → ${addr.hostAddress}）")
            }
        }
    }

    private fun isSameOrigin(a: okhttp3.HttpUrl, b: okhttp3.HttpUrl?): Boolean =
        b != null &&
            a.scheme.equals(b.scheme, ignoreCase = true) &&
            a.host.equals(b.host, ignoreCase = true) &&
            a.port == b.port

    private fun safeOAuthClient(base: OkHttpClient, targetUrl: okhttp3.HttpUrl, allowedOriginUrl: String?): OkHttpClient {
        val sameOrigin = isSameOrigin(targetUrl, allowedOriginUrl?.toHttpUrlOrNull())
        return base.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .dns(
                Dns { hostname ->
                    val host = hostname.trim().lowercase().trim('[', ']').trimEnd('.')
                    if (WebGrabSsrfGuard.isMetadataHost(host)) {
                        throw UnknownHostException("SSRF 防护拦截：禁止 OAuth 访问云元数据域名「$host」")
                    }
                    if (!sameOrigin && WebGrabSsrfGuard.isLocalHostName(host)) {
                        throw UnknownHostException("SSRF 防护拦截：禁止 OAuth 访问跨源本地/保留域名「$host」")
                    }
                    val addrs = base.dns.lookup(hostname)
                    if (addrs.isEmpty()) {
                        throw UnknownHostException("SSRF 防护拦截：OAuth 域名未解析出有效地址（$host）")
                    }
                    try {
                        checkResolvedAddresses(host, addrs, sameOrigin)
                    } catch (e: IllegalStateException) {
                        throw UnknownHostException(e.message ?: "SSRF 防护拦截：$host")
                    }
                    addrs
                },
            )
            .build()
    }

    private suspend fun executeJson(
        http: OkHttpClient,
        json: Json,
        req: Request,
        allowedOriginUrl: String?,
    ): JsonObject {
        val safeHttp = safeOAuthClient(http, req.url, allowedOriginUrl)
        val call = safeHttp.newCall(req)
        call.timeout().timeout(OAUTH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        call.awaitResponse().use { resp ->
            val body = readBodyCapped(resp.body)
            if (!resp.isSuccessful) {
                val err = runCatching { json.parseToJsonElement(body).obj() }.getOrNull()
                val detail = err?.get("error_description")?.str() ?: err?.get("error")?.str() ?: body.take(180)
                error("OAuth HTTP ${resp.code}: $detail")
            }
            return json.parseToJsonElement(body).obj() ?: error("OAuth 响应不是 JSON 对象")
        }
    }

    private fun readBodyCapped(body: okhttp3.ResponseBody?): String {
        if (body == null) return ""
        if (body.contentLength() > MAX_OAUTH_JSON_BYTES.toLong()) {
            error("OAuth 响应体超过 1 MiB 安全上限")
        }
        val bytes = body.byteStream().use { stream -> readStreamCapped(stream, MAX_OAUTH_JSON_BYTES) }
        return String(bytes, Charsets.UTF_8)
    }

    private fun readStreamCapped(stream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val want = minOf(buf.size, maxBytes + 1 - total)
            val n = stream.read(buf, 0, want)
            if (n < 0) break
            total += n
            if (total > maxBytes) error("OAuth 响应体超过 1 MiB 安全上限")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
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

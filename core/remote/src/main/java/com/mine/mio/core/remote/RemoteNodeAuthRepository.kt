package com.mine.mio.core.remote

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.NodeAuthRepository
import com.mine.mio.core.model.CreatedNodeApiToken
import com.mine.mio.core.model.NodeApiToken
import com.mine.mio.core.model.NodeAuthLoginResult
import com.mine.mio.core.model.NodeAuthSession
import com.mine.mio.core.model.NodeAuthStatus
import com.mine.mio.core.model.NodeRecoveryCodesResult
import com.mine.mio.core.model.NodeTotpEnableResult
import com.mine.mio.core.model.NodeTotpSetup
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.server.api.ApiTokenItemDto
import com.mine.mio.core.server.api.AuthChangePasswordRequestDto
import com.mine.mio.core.server.api.AuthLoginRequestDto
import com.mine.mio.core.server.api.AuthLoginResponseDto
import com.mine.mio.core.server.api.AuthOkResponseDto
import com.mine.mio.core.server.api.AuthRecoveryCodesResponseDto
import com.mine.mio.core.server.api.AuthSessionItemDto
import com.mine.mio.core.server.api.AuthSetupRequestDto
import com.mine.mio.core.server.api.AuthStatusDto
import com.mine.mio.core.server.api.AuthTotpDisableRequestDto
import com.mine.mio.core.server.api.AuthTotpEnableRequestDto
import com.mine.mio.core.server.api.AuthTotpEnableResponseDto
import com.mine.mio.core.server.api.AuthTotpSetupRequestDto
import com.mine.mio.core.server.api.AuthTotpSetupResponseDto
import com.mine.mio.core.server.api.AuthTotpVerifyLoginDto
import com.mine.mio.core.server.api.CreateApiTokenRequestDto
import com.mine.mio.core.server.api.CreateApiTokenResponseDto
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicReference

/**
 * 远端/本地节点安全中心仓储：
 * - 通过 `POST /api/v1/auth/admin-session` 取得短命 15 分钟 `X-Mio-Admin-Session` 头并仅存于内存；
 * - 所有令牌吊销/过期清理均基于 `compareAndSet(sentToken, null)` 或前置 `getAndSet(null)`，杜绝并发重登/刷新误清空新令牌。
 */
internal class RemoteNodeAuthRepository(
    private val client: RemoteHttpClient,
) : NodeAuthRepository {
    private val adminSessionToken = AtomicReference<String?>(null)

    override fun hasAdminSession(): Boolean = !adminSessionToken.get().isNullOrBlank()

    override fun clearAdminSession() {
        adminSessionToken.set(null)
    }

    override suspend fun logoutAdminSession() {
        // 先原子剥离旧令牌，再异步通知服务端吊销，避免用户立即重新解锁时旧登出回包误删新令牌
        val tok = adminSessionToken.getAndSet(null)?.takeIf { it.isNotBlank() } ?: return
        runSuspendCatching {
            client.postEmpty<AuthOkResponseDto>(
                "/auth/logout",
                headers = mapOf(HEADER_ADMIN_SESSION to tok),
            )
        }.onFailure { err ->
            MineLog.w(TAG, "主动注销远端管理员会话失败，已本地清空内存会话令牌", err)
        }
    }

    private fun headersFor(token: String?): Map<String, String> =
        if (!token.isNullOrBlank()) mapOf(HEADER_ADMIN_SESSION to token) else emptyMap()

    private suspend inline fun <T> withAdminGuard(
        clearOn401: Boolean,
        block: suspend (headers: Map<String, String>) -> T,
    ): T {
        val sentToken = adminSessionToken.get()?.takeIf { it.isNotBlank() }
        return try {
            block(headersFor(sentToken))
        } catch (e: RemoteApiException) {
            val expired401 = e.statusCode == 401 && (
                clearOn401 || e.message.contains("请先使用管理员账号登录")
            )
            if (sentToken != null && (e.statusCode == 403 || expired401)) {
                adminSessionToken.compareAndSet(sentToken, null)
            }
            throw e
        }
    }

    override suspend fun fetchStatus(): NodeAuthStatus {
        val sentToken = adminSessionToken.get()?.takeIf { it.isNotBlank() }
        val dto: AuthStatusDto = client.get("/auth/status", headers = headersFor(sentToken))
        if (sentToken != null && dto.principalKind != "admin_session") {
            adminSessionToken.compareAndSet(sentToken, null)
        }
        return NodeAuthStatus(
            authRequired = dto.authRequired,
            authenticated = dto.authenticated,
            setupRequired = dto.setupRequired,
            requiresSetupCode = dto.requiresSetupCode,
            totpEnabled = dto.totpEnabled,
            adminUsername = dto.adminUsername,
            principalKind = dto.principalKind,
            nodeId = dto.nodeId,
            nodeName = dto.nodeName,
            webMode = dto.webMode,
        )
    }

    override suspend fun setupAdmin(
        username: String,
        password: String,
        setupCode: String,
    ): NodeAuthLoginResult {
        client.post<AuthSetupRequestDto, AuthLoginResponseDto>(
            "/auth/setup",
            AuthSetupRequestDto(
                username = username.trim(),
                password = password,
                setupCode = setupCode.trim(),
                remember = false,
            ),
        )
        return openAdminSession(username.trim(), password)
    }

    override suspend fun openAdminSession(
        username: String,
        password: String,
    ): NodeAuthLoginResult {
        val dto: AuthLoginResponseDto = client.post(
            "/auth/admin-session",
            AuthLoginRequestDto(
                username = username.trim(),
                password = password,
                remember = false,
            ),
        )
        if (dto.authenticated && !dto.adminSessionToken.isNullOrBlank()) {
            adminSessionToken.set(dto.adminSessionToken)
        }
        return dto.toDomain()
    }

    override suspend fun verifyTotpLogin(
        challengeToken: String,
        code: String,
    ): NodeAuthLoginResult {
        val dto: AuthLoginResponseDto = client.post(
            "/auth/login/totp",
            AuthTotpVerifyLoginDto(
                challengeToken = challengeToken,
                code = code.trim(),
            ),
        )
        if (dto.authenticated && !dto.adminSessionToken.isNullOrBlank()) {
            adminSessionToken.set(dto.adminSessionToken)
        }
        return dto.toDomain()
    }

    override suspend fun changePassword(
        currentPassword: String,
        newPassword: String,
        revokeOtherSessions: Boolean,
    ) = withAdminGuard(clearOn401 = false) { headers ->
        client.post<AuthChangePasswordRequestDto, AuthOkResponseDto>(
            "/auth/password",
            AuthChangePasswordRequestDto(
                currentPassword = currentPassword,
                newPassword = newPassword,
                revokeOtherSessions = revokeOtherSessions,
            ),
            headers = headers,
        )
        Unit
    }

    override suspend fun listSessions(): List<NodeAuthSession> = withAdminGuard(clearOn401 = true) { headers ->
        val items: List<AuthSessionItemDto> = client.get("/auth/sessions", headers = headers)
        items.map {
            NodeAuthSession(
                id = it.id,
                label = it.label,
                userAgent = it.userAgent,
                ipAddr = it.ipAddr,
                createdAt = it.createdAt,
                lastSeenAt = it.lastSeenAt,
                expiresAt = it.expiresAt,
                current = it.current,
            )
        }
    }

    override suspend fun revokeSession(id: String) = withAdminGuard(clearOn401 = true) { headers ->
        val encoded = URLEncoder.encode(id, "UTF-8")
        client.delete<AuthOkResponseDto>("/auth/sessions/$encoded", headers = headers)
        Unit
    }

    override suspend fun revokeAllSessions() = withAdminGuard(clearOn401 = true) { headers ->
        val tok = headers[HEADER_ADMIN_SESSION]
        client.postEmpty<AuthOkResponseDto>("/auth/logout?all=true", headers = headers)
        if (tok != null) {
            adminSessionToken.compareAndSet(tok, null)
        } else {
            adminSessionToken.set(null)
        }
        Unit
    }

    override suspend fun listApiTokens(): List<NodeApiToken> = withAdminGuard(clearOn401 = true) { headers ->
        val items: List<ApiTokenItemDto> = client.get("/auth/tokens", headers = headers)
        items.map { it.toDomain() }
    }

    override suspend fun createApiToken(
        name: String,
        currentPassword: String,
        expiresInDays: Int?,
    ): CreatedNodeApiToken = withAdminGuard(clearOn401 = false) { headers ->
        val dto: CreateApiTokenResponseDto = client.post(
            "/auth/tokens",
            CreateApiTokenRequestDto(
                name = name.trim(),
                currentPassword = currentPassword,
                expiresInDays = expiresInDays,
            ),
            headers = headers,
        )
        CreatedNodeApiToken(
            item = dto.item.toDomain(),
            token = dto.token,
        )
    }

    override suspend fun revokeApiToken(id: String) = withAdminGuard(clearOn401 = true) { headers ->
        val encoded = URLEncoder.encode(id, "UTF-8")
        client.delete<AuthOkResponseDto>("/auth/tokens/$encoded", headers = headers)
        Unit
    }

    override suspend fun getTotpStatus(): NodeRecoveryCodesResult = withAdminGuard(clearOn401 = true) { headers ->
        val dto: AuthRecoveryCodesResponseDto = client.get("/auth/totp/status", headers = headers)
        NodeRecoveryCodesResult(
            ok = dto.ok,
            remaining = dto.remaining,
            recoveryCodes = dto.recoveryCodes,
        )
    }

    override suspend fun beginTotpSetup(currentPassword: String): NodeTotpSetup = withAdminGuard(clearOn401 = false) { headers ->
        val dto: AuthTotpSetupResponseDto = client.post(
            "/auth/totp/setup",
            AuthTotpSetupRequestDto(currentPassword = currentPassword),
            headers = headers,
        )
        NodeTotpSetup(
            secretBase32 = dto.secretBase32,
            otpauthUri = dto.otpauthUri,
            qrSize = dto.qrSize,
            qrModules = dto.qrModules,
        )
    }

    override suspend fun enableTotp(code: String): NodeTotpEnableResult = withAdminGuard(clearOn401 = false) { headers ->
        val dto: AuthTotpEnableResponseDto = client.post(
            "/auth/totp/enable",
            AuthTotpEnableRequestDto(code = code.trim()),
            headers = headers,
        )
        NodeTotpEnableResult(ok = dto.ok, recoveryCodes = dto.recoveryCodes)
    }

    override suspend fun disableTotp(currentPassword: String, code: String) = withAdminGuard(clearOn401 = false) { headers ->
        client.post<AuthTotpDisableRequestDto, AuthOkResponseDto>(
            "/auth/totp/disable",
            AuthTotpDisableRequestDto(currentPassword = currentPassword, code = code.trim()),
            headers = headers,
        )
        Unit
    }

    override suspend fun regenerateRecoveryCodes(
        currentPassword: String,
        code: String,
    ): NodeRecoveryCodesResult = withAdminGuard(clearOn401 = false) { headers ->
        val dto: AuthRecoveryCodesResponseDto = client.post(
            "/auth/totp/recovery-codes/regenerate",
            AuthTotpDisableRequestDto(currentPassword = currentPassword, code = code.trim()),
            headers = headers,
        )
        NodeRecoveryCodesResult(
            ok = dto.ok,
            remaining = dto.remaining,
            recoveryCodes = dto.recoveryCodes,
        )
    }

    private fun AuthLoginResponseDto.toDomain() = NodeAuthLoginResult(
        authenticated = authenticated,
        requiresTotp = requiresTotp,
        challengeToken = challengeToken,
        adminSessionToken = adminSessionToken,
        usedRecoveryCode = usedRecoveryCode,
        username = username,
    )

    private fun ApiTokenItemDto.toDomain() = NodeApiToken(
        id = id,
        name = name,
        prefix = prefix,
        createdAt = createdAt,
        lastUsedAt = lastUsedAt,
        expiresAt = expiresAt,
    )

    private companion object {
        const val TAG = "RemoteNodeAuthRepo"
        const val HEADER_ADMIN_SESSION = "X-Mio-Admin-Session"
    }
}

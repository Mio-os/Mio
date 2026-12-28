package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.CreatedNodeApiToken
import com.mine.mio.core.model.NodeApiToken
import com.mine.mio.core.model.NodeAuthLoginResult
import com.mine.mio.core.model.NodeAuthSession
import com.mine.mio.core.model.NodeAuthStatus
import com.mine.mio.core.model.NodeRecoveryCodesResult
import com.mine.mio.core.model.NodeTotpEnableResult
import com.mine.mio.core.model.NodeTotpSetup

/**
 * 节点安全中心端口：管理当前所连节点的管理员账号、持久化网页会话、独立 API PAT 令牌与 TOTP 二步验证。
 * 原生客户端通过短命内存 `X-Mio-Admin-Session` 头执行高敏操作，不把管理员会话持久化到磁盘，切节点自动销毁。
 */
interface NodeAuthRepository {
    fun hasAdminSession(): Boolean = false

    fun clearAdminSession() = Unit

    suspend fun logoutAdminSession() = clearAdminSession()

    suspend fun fetchStatus(): NodeAuthStatus = NodeAuthStatus()

    suspend fun setupAdmin(
        username: String,
        password: String,
        setupCode: String = "",
    ): NodeAuthLoginResult = NodeAuthLoginResult()

    suspend fun openAdminSession(
        username: String,
        password: String,
    ): NodeAuthLoginResult = NodeAuthLoginResult()

    suspend fun verifyTotpLogin(
        challengeToken: String,
        code: String,
    ): NodeAuthLoginResult = NodeAuthLoginResult()

    suspend fun changePassword(
        currentPassword: String,
        newPassword: String,
        revokeOtherSessions: Boolean = false,
    ) = Unit

    suspend fun listSessions(): List<NodeAuthSession> = emptyList()

    suspend fun revokeSession(id: String) = Unit

    suspend fun revokeAllSessions() = Unit

    suspend fun listApiTokens(): List<NodeApiToken> = emptyList()

    suspend fun createApiToken(
        name: String,
        currentPassword: String,
        expiresInDays: Int? = null,
    ): CreatedNodeApiToken = throw UnsupportedOperationException("当前节点未启用安全中心")

    suspend fun revokeApiToken(id: String) = Unit

    suspend fun getTotpStatus(): NodeRecoveryCodesResult = NodeRecoveryCodesResult(ok = false, remaining = 0)

    suspend fun beginTotpSetup(currentPassword: String): NodeTotpSetup =
        throw UnsupportedOperationException("当前节点未启用安全中心")

    suspend fun enableTotp(code: String): NodeTotpEnableResult =
        throw UnsupportedOperationException("当前节点未启用安全中心")

    suspend fun disableTotp(currentPassword: String, code: String) = Unit

    suspend fun regenerateRecoveryCodes(
        currentPassword: String,
        code: String,
    ): NodeRecoveryCodesResult = throw UnsupportedOperationException("当前节点未启用安全中心")
}

object NoopNodeAuthRepository : NodeAuthRepository

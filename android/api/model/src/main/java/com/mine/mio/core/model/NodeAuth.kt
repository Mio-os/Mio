package com.mine.mio.core.model

import kotlinx.serialization.Serializable

/** 节点三层认证状态摘要（对应服务端 `GET /api/v1/auth/status`）。 */
@Serializable
data class NodeAuthStatus(
    val authRequired: Boolean = false,
    val authenticated: Boolean = false,
    val setupRequired: Boolean = false,
    val requiresSetupCode: Boolean = false,
    val totpEnabled: Boolean = false,
    val adminUsername: String? = null,
    val principalKind: String? = null,
    val nodeId: String = "",
    val nodeName: String = "",
    val webMode: Boolean = false,
)

/** 管理员登录 / 创建短命安全中心会话响应（支持 Stage 3 两步 TOTP 挑战）。 */
@Serializable
data class NodeAuthLoginResult(
    val authenticated: Boolean = false,
    val requiresTotp: Boolean = false,
    val challengeToken: String? = null,
    val adminSessionToken: String? = null,
    val usedRecoveryCode: Boolean = false,
    val username: String = "",
)

/** 持久化网页登录会话条目（对应 `auth_sessions`）。 */
@Serializable
data class NodeAuthSession(
    val id: String,
    val label: String,
    val userAgent: String,
    val ipAddr: String,
    val createdAt: Long,
    val lastSeenAt: Long,
    val expiresAt: Long,
    val current: Boolean,
)

/** 命名设备 API 连接令牌（PAT）脱敏元数据（服务端仅存不可逆哈希）。 */
@Serializable
data class NodeApiToken(
    val id: String,
    val name: String,
    val prefix: String,
    val createdAt: Long,
    val lastUsedAt: Long? = null,
    val expiresAt: Long? = null,
)

/** 新建 PAT 令牌的一次性响应：`token` 明文仅此一次展示。 */
@Serializable
data class CreatedNodeApiToken(
    val item: NodeApiToken,
    val token: String,
)

/** TOTP 二步验证绑定初始化材料（离线二维码矩阵 + Base32 密钥）。 */
@Serializable
data class NodeTotpSetup(
    val secretBase32: String,
    val otpauthUri: String,
    val qrSize: Int,
    val qrModules: List<Int>,
)

/** TOTP 启用成功响应（8 个一次性应急恢复码）。 */
@Serializable
data class NodeTotpEnableResult(
    val ok: Boolean,
    val recoveryCodes: List<String>,
)

/** TOTP 恢复码状态与重新生成结果。 */
@Serializable
data class NodeRecoveryCodesResult(
    val ok: Boolean,
    val remaining: Int,
    val recoveryCodes: List<String> = emptyList(),
)

package com.mine.mio.core.server.api

import kotlinx.serialization.Serializable

@Serializable
data class AuthStatusDto(
    val authRequired: Boolean = false,
    val authenticated: Boolean = false,
    val setupRequired: Boolean = false,
    val requiresSetupCode: Boolean = false,
    val totpEnabled: Boolean = false,
    val adminUsername: String? = null,
    val principalKind: String? = null,
    val nodeId: String = "",
    val nodeName: String = "",
    val displayName: String = "",
    val hasAvatar: Boolean = false,
    val avatarUrl: String? = null,
    val webMode: Boolean = false,
)

@Serializable
data class AuthSetupRequestDto(
    val username: String,
    val password: String,
    val setupCode: String = "",
    val remember: Boolean = true,
)

@Serializable
data class AuthLoginRequestDto(
    val username: String,
    val password: String,
    val remember: Boolean = false,
)

@Serializable
data class AuthLoginResponseDto(
    val authenticated: Boolean = false,
    val requiresTotp: Boolean = false,
    val challengeToken: String? = null,
    val adminSessionToken: String? = null,
    val usedRecoveryCode: Boolean = false,
    val nodeId: String = "",
    val nodeName: String = "",
    val username: String = "",
    val remember: Boolean = false,
)

@Serializable
data class AuthChangePasswordRequestDto(
    val currentPassword: String,
    val newPassword: String,
    val revokeOtherSessions: Boolean = false,
)

@Serializable
data class AuthSessionItemDto(
    val id: String,
    val label: String = "",
    val userAgent: String = "",
    val ipAddr: String = "",
    val createdAt: Long = 0L,
    val lastSeenAt: Long = 0L,
    val expiresAt: Long = 0L,
    val current: Boolean = false,
)

@Serializable
data class ApiTokenItemDto(
    val id: String,
    val name: String,
    val prefix: String,
    val createdAt: Long = 0L,
    val lastUsedAt: Long? = null,
    val expiresAt: Long? = null,
)

@Serializable
data class CreateApiTokenRequestDto(
    val name: String,
    val currentPassword: String,
    val expiresInDays: Int? = null,
)

@Serializable
data class CreateApiTokenResponseDto(
    val item: ApiTokenItemDto,
    val token: String,
)

@Serializable
data class AuthTotpVerifyLoginDto(
    val challengeToken: String,
    val code: String,
)

@Serializable
data class AuthTotpSetupRequestDto(
    val currentPassword: String,
)

@Serializable
data class AuthTotpSetupResponseDto(
    val secretBase32: String,
    val otpauthUri: String,
    val qrSize: Int,
    val qrModules: List<Int>,
)

@Serializable
data class AuthTotpEnableRequestDto(
    val code: String,
)

@Serializable
data class AuthTotpEnableResponseDto(
    val ok: Boolean = false,
    val recoveryCodes: List<String> = emptyList(),
)

@Serializable
data class AuthTotpDisableRequestDto(
    val currentPassword: String,
    val code: String,
)

@Serializable
data class AuthRecoveryCodesResponseDto(
    val ok: Boolean = false,
    val remaining: Int = 0,
    val recoveryCodes: List<String> = emptyList(),
)

@Serializable
data class AuthOkResponseDto(
    val ok: Boolean = true,
)

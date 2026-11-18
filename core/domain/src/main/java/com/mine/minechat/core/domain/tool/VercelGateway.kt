package com.mine.minechat.core.domain.tool

interface VercelGateway {
    suspend fun search(query: String): VercelGatewayResult
    suspend fun fetch(url: String): VercelGatewayResult
}

sealed interface VercelGatewayResult {
    data class Success(val text: String, val sourceUrls: List<String> = emptyList()) : VercelGatewayResult
    enum class Failure : VercelGatewayResult {
        NOT_CONFIGURED, AUTHENTICATION, ACCESS, BUDGET, RATE_LIMIT, NETWORK, UPSTREAM,
        INVALID_RESPONSE, UNCONFIRMED_EXECUTION,
    }
}

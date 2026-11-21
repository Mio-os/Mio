package com.mine.minechat.core.network.transport

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType

// 鉴权头唯一收口（transport 层）；不接管取消/超时/重试，不处理依赖请求体的条件头（见 chat/ClaudeBetaHeaders）
internal object Auth {

    // Anthropic API 版本号：唯一权威，不要在能力里写字面量
    const val ANTHROPIC_VERSION = "2023-06-01"

    // 按协议族返回鉴权头（OpenAI 系 Bearer / Anthropic x-api-key / Google x-goog-api-key）；密钥一律 trim
    fun headers(provider: Provider): Map<String, String> = when (provider.type) {
        ProviderType.OpenAI,
        ProviderType.OpenAIResponses,
        -> mapOf("Authorization" to "Bearer ${provider.apiKey.trim()}")
        ProviderType.Claude -> mapOf(
            "x-api-key" to provider.apiKey.trim(),
            "anthropic-version" to ANTHROPIC_VERSION,
        )
        ProviderType.Google -> mapOf("x-goog-api-key" to provider.apiKey.trim())
    }
}

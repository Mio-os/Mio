package com.mine.mio.core.network.transport

import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.requestBaseUrl
import com.mine.mio.core.model.requestEndpoint
import com.mine.mio.core.model.requestPath

// 传输层三件套唯一收口：鉴权头（Auth）、端点解析（Endpoint）、非 2xx 中文错误映射（HttpFailure）。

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

internal object Endpoint {

    // 基址：配置优先、类型默认兜底，去尾斜杠（防拼出 // 被 404）
    fun baseUrl(provider: Provider): String = provider.requestBaseUrl()

    // 端点路径：配置优先、类型默认兜底，规范前导斜杠（空路径返回空串）
    fun path(provider: Provider): String = provider.requestPath()

    // 常用组合：{baseUrl}{path}
    fun url(provider: Provider): String = provider.requestEndpoint()
}

internal object HttpFailure {

    // 状态码 → 用户可读文案；未知码回退「请求失败（码）」
    fun message(code: Int): String = when (code) {
        400 -> "请求被拒绝（400）：请求参数不符合服务端要求"
        401 -> "认证失败（401）：API 密钥无效或已过期，请检查提供商设置"
        403 -> "无访问权限（403）：密钥被拒绝或无权访问该模型"
        404 -> "接口不存在（404）：请检查基础地址与模型 ID"
        429 -> "触发限流（429）：请求过频或余额不足，请稍后重试"
        in 500..599 -> "服务端错误（$code）：服务暂时不可用，请稍后重试"
        else -> "请求失败（$code）"
    }
}

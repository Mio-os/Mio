package com.mine.minechat.core.network.transport

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType

/**
 * 鉴权头唯一收口（transport 层）。
 *
 * 病根：三套鉴权头在 chat 与远端模型目录**各写一遍**——
 * `x-api-key` + `anthropic-version` 在 `ClaudeStreamFormat` 与 `RemoteModelRepositoryImpl` 逐字重复，
 * `x-goog-api-key` 同理。后果不是重复代码，是**漂移隐患**：`anthropic-version` 升版时改一处漏一处，
 * 表现为「聊天能通、取模型列表 400」，两边报错形态还完全不同，极难定位。本件把版本号收成常量，
 * 让「改一处」成为可能。
 *
 * **边界（重要，勿扩）**：
 * - 返回 [Map]，由调用方决定怎么挂（OkHttp `addHeader` 逐条挂 / 或直接喂给 Request.Builder）。
 * - **不接管取消、超时、重试**——那些归能力层，见 `design/功能/网络传输层模块化/方案.md` §2.3。
 * - **不处理条件头**：Claude 的 `anthropic-beta` 取决于**请求体**里是否写了特定字段
 *   （`block_binding` / `display:"updates"`），属协议语义，留在 `chat/ClaudeBetaHeaders.kt`，
 *   由能力侧在本件返回的 Map 之上追加。
 */
internal object Auth {

    /** Anthropic API 版本号：**唯一权威**，不要再在任何能力里写字面量。 */
    const val ANTHROPIC_VERSION = "2023-06-01"

    /**
     * 按协议族返回鉴权头。
     *
     * - OpenAI 兼容（含一切 OpenAI 系网关 / 硅基流动 / DeepSeek / vLLM）：`Authorization: Bearer`
     * - Anthropic：`x-api-key` + `anthropic-version`（**不是** Bearer；挂错头官方回 401）
     * - Google：`x-goog-api-key`（**不是** Bearer，也不是 query 参数 `key=`）
     *
     * ⚠ 密钥一律 `trim()`：用户复制时常带首尾空白/换行，未 trim 时官方回 401 而报错文本不提示空白，
     * 属历史踩坑（此前每处手写 trim 正因如此，现收口于此）。
     */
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

package com.mine.minechat.core.model

/**
 * 一次补全的 token 用量（各 provider 归一，对齐 MR `TokenUsage`）：
 *   - [promptTokens] 输入 token；[cachedTokens] 其中命中的缓存部分
 *   - [completionTokens] 输出 token
 * 服务端不回 usage 时为 null（统计行据此隐藏）。
 */
data class TokenUsage(
    val promptTokens: Int = 0,
    val cachedTokens: Int = 0,
    val completionTokens: Int = 0,
)
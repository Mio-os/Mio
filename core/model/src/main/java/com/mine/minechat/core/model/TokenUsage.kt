package com.mine.minechat.core.model

// 一次补全的 token 用量（各 provider 归一）：promptTokens 输入、cachedTokens 其中缓存命中、completionTokens 输出
data class TokenUsage(
    val promptTokens: Int = 0,
    val cachedTokens: Int = 0,
    val completionTokens: Int = 0,
)
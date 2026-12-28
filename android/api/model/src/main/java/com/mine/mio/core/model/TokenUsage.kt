package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 一次补全的 token 用量（各 provider 归一）：promptTokens 输入、cachedTokens 其中缓存命中、completionTokens 输出
@Serializable
data class TokenUsage(
    val promptTokens: Int = 0,
    val cachedTokens: Int = 0,
    val completionTokens: Int = 0,
    val reported: ReportedTokens? = null,
)

/** 保留服务商省略与显式零的差异。Claude 的基本输入不含缓存，合并分帧后再归一。 */
@Serializable
data class ReportedTokens(
    val input: Int?, val output: Int?, val read: Int?, val write: Int? = null,
    val exclusiveInput: Boolean = false,
) {
    val totalInput get() = input?.let { if (exclusiveInput) it + (read ?: 0) + (write ?: 0) else it }
    fun merge(next: ReportedTokens) = ReportedTokens(next.input ?: input, next.output ?: output,
        next.read ?: read, next.write ?: write, exclusiveInput)
    fun usage() = TokenUsage(totalInput ?: 0, read ?: 0, output ?: 0, this)
}

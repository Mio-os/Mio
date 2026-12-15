package com.mine.mio.core.agent.runtime

import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.math.min
import kotlin.random.Random

// LLM 瞬态重试策略配置：支持经 HarnessManifest.withConfig(LLM_RETRY, ...) 覆盖重试次数与退避窗口。
data class LlmRetryConfig(
    val maxRetries: Int = LlmRetryPolicy.MAX_RETRIES,
    val backoffBaseMs: Long = 1_000L,
    val backoffCapMs: Long = 30_000L,
    val transientKeywords: List<String> = DEFAULT_TRANSIENT_KEYWORDS,
) {
    companion object {
        val DEFAULT_TRANSIENT_KEYWORDS = listOf(
            "connection", "timeout", "timed out", "reset", "unavailable", "overloaded", "eof", "提前断开",
        )
    }
}

// LLM 请求重试策略（纯决策）：4xx 致错直接停，429/5xx/网络瞬断梯度重试（指数退避 + 抖动，Retry-After 优先）。
// 已发出任何内容一律不重试（该判断由 caller 用 parts 增量守卫）。
object LlmRetryPolicy {

    // 总尝试 = 1 次首发 + MAX_RETRIES 次重试（对齐 docs/specs/agent-limits.md）。
    const val MAX_RETRIES = 5

    sealed class Decision {
        object Stop : Decision()
        data class Retry(val delayMs: Long) : Decision()
    }

    // streamOnce 把 ChatStreamEvent.Failed 转成这个异常抛出（携带状态码，供分类）。
    class LlmRequestFailed(val statusCode: Int?, val retryAfterMs: Long?, message: String) : RuntimeException(message)

    // 分类：给异常与「本轮是否已发出内容」，判停或判重试。
    fun classify(
        e: Throwable,
        emittedContent: Boolean,
        retriesSoFar: Int,
        config: LlmRetryConfig = LlmRetryConfig(),
    ): Decision {
        if (emittedContent || retriesSoFar >= config.maxRetries) return Decision.Stop
        return when (e) {
            is LlmRequestFailed -> classifyByStatus(e.statusCode, e.message, e.retryAfterMs, retriesSoFar, config)
            // 网络瞬断：IOException = 瞬态
            is IOException -> Decision.Retry(backoff(retriesSoFar, null, config))
            else -> Decision.Stop // 未知异常保守停
        }
    }

    private fun classifyByStatus(
        code: Int?,
        message: String?,
        retryAfterMs: Long?,
        retriesSoFar: Int,
        config: LlmRetryConfig,
    ): Decision = when {
        // 没钱/密钥错/没权限/请求体错/模型不存在——重试同样错
        code == 400 || code == 401 || code == 402 || code == 403 || code == 404 || code == 422 -> Decision.Stop
        // 限流/网关/服务端瞬态
        code == 408 || code == 429 || code == 500 || code == 502 || code == 503 || code == 504 ->
            Decision.Retry(backoff(retriesSoFar, retryAfterMs, config))
        // 无状态码：按瞬态关键词保守判重试，其余停
        code == null && isTransientMessage(message, config.transientKeywords) ->
            Decision.Retry(backoff(retriesSoFar, null, config))
        else -> Decision.Stop
    }

    // 无状态码时的瞬态关键词。
    private fun isTransientMessage(message: String?, keywords: List<String>): Boolean {
        val m = message ?: return false
        return keywords.any { m.contains(it, ignoreCase = true) }
    }

    // 重试原因（人话，UI 转圈旁直显）：状态码优先，其次异常族——用户至少知道「为什么在重试」。
    // 429 是最常见的一档（请求过频），网络族按「连不上 / 超时 / 断开」分开说，避免统一糊成「网络错误」。
    fun reasonOf(e: Throwable): String = when (e) {
        is LlmRequestFailed -> when (e.statusCode) {
            429 -> "429 请求过频"
            408 -> "408 请求超时"
            null -> "网络瞬断"
            else -> "服务端错误 ${e.statusCode}"
        }
        // SocketTimeoutException / InterruptedIOException 是 IOException 的子类，必须先于父类分支
        is SocketTimeoutException -> "请求超时"
        is InterruptedIOException -> "请求超时"
        is UnknownHostException -> "无法连接服务器"
        is ConnectException -> "无法连接服务器"
        is IOException -> "网络断开"
        else -> "请求失败"
    }

    // 指数退避：base × 2^n + 70%~130% 抖动；Retry-After 在场时取 max(指数, Retry-After)；均受上限约束。
    private fun backoff(retriesSoFar: Int, retryAfterMs: Long?, config: LlmRetryConfig): Long {
        val exp = min(config.backoffBaseMs shl retriesSoFar.coerceAtMost(20), config.backoffCapMs)
        val raw = maxOf(exp, retryAfterMs ?: 0L)
        val jitter = raw * (70 + Random.nextInt(61)) / 100
        return min(jitter, maxOf(config.backoffCapMs, retryAfterMs ?: 0L))
    }
}

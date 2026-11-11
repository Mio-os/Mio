package com.mine.minechat.core.agent.runtime

import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.math.min
import kotlin.random.Random

// LLM 请求重试策略（纯决策）：4xx 致错直接停，429/5xx/网络瞬断梯度重试（指数退避 + 抖动，Retry-After 优先）。
// 已发出任何内容一律不重试（该判断由 caller 用 parts 增量守卫）。
object LlmRetryPolicy {

    // 总尝试 = 1 次首发 + MAX_RETRIES 次重试。
    const val MAX_RETRIES = 3
    private const val BACKOFF_BASE_MS = 1_000L
    private const val BACKOFF_CAP_MS = 30_000L

    sealed class Decision {
        object Stop : Decision()
        data class Retry(val delayMs: Long) : Decision()
    }

    // streamOnce 把 ChatStreamEvent.Failed 转成这个异常抛出（携带状态码，供分类）。
    class LlmRequestFailed(val statusCode: Int?, val retryAfterMs: Long?, message: String) : RuntimeException(message)

    // 分类：给异常与「本轮是否已发出内容」，判停或判重试。
    fun classify(e: Throwable, emittedContent: Boolean, retriesSoFar: Int): Decision {
        if (emittedContent || retriesSoFar >= MAX_RETRIES) return Decision.Stop
        return when (e) {
            is LlmRequestFailed -> classifyByStatus(e.statusCode, e.message, e.retryAfterMs, retriesSoFar)
            // 网络瞬断：IOException = 瞬态
            is IOException -> Decision.Retry(backoff(retriesSoFar, null))
            else -> Decision.Stop // 未知异常保守停
        }
    }

    private fun classifyByStatus(code: Int?, message: String?, retryAfterMs: Long?, retriesSoFar: Int): Decision = when {
        // 没钱/密钥错/没权限/请求体错/模型不存在——重试同样错
        code == 400 || code == 401 || code == 402 || code == 403 || code == 404 || code == 422 -> Decision.Stop
        // 限流/网关/服务端瞬态
        code == 408 || code == 429 || code == 500 || code == 502 || code == 503 || code == 504 ->
            Decision.Retry(backoff(retriesSoFar, retryAfterMs))
        // 无状态码：按瞬态关键词保守判重试，其余停
        code == null && isTransientMessage(message) -> Decision.Retry(backoff(retriesSoFar, null))
        else -> Decision.Stop
    }

    // 无状态码时的瞬态关键词。
    private fun isTransientMessage(message: String?): Boolean {
        val m = message ?: return false
        return listOf("connection", "timeout", "timed out", "reset", "unavailable", "overloaded", "eof", "提前断开")
            .any { m.contains(it, ignoreCase = true) }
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

    // 指数退避：1s × 2^n + 70%~130% 抖动；Retry-After 在场时取 max(指数, Retry-After)；均受上限约束。
    private fun backoff(retriesSoFar: Int, retryAfterMs: Long?): Long {
        val exp = min(BACKOFF_BASE_MS shl retriesSoFar, BACKOFF_CAP_MS)
        val raw = maxOf(exp, retryAfterMs ?: 0L)
        val jitter = raw * (70 + Random.nextInt(61)) / 100
        return min(jitter, maxOf(BACKOFF_CAP_MS, retryAfterMs ?: 0L))
    }
}

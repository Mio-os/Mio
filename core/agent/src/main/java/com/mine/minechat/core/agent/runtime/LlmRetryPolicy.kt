package com.mine.minechat.core.agent.runtime

import java.io.IOException
import kotlin.math.min
import kotlin.random.Random

/**
 * P8-4：LLM 请求重试策略（纯决策，2026-11-02 用户拍板）。
 *
 * 分两类：
 * - **直接停止**：401/402/403（密钥错/没钱/没权限）、400/404/422（请求体/模型本身有错）——重试无意义；
 * - **梯度重试**：429 限流（Retry-After 头优先）、408/500/502/503/504 网关与服务端瞬态、网络瞬断（IOException）。
 *
 * 安全边界：**已发出任何内容（思考/文本）一律不重试**——重试会从零开始，与已渲染的半截内容重复；
 * 该判断由 caller（ChatAgentPorts.request）用 parts 增量守卫，本类只做分类与退避计算。
 *
 * 退避：1s × 2^n（1s→2s→4s）+ ±30% 抖动，单次上限 [BACKOFF_CAP_MS]；429 的 Retry-After 优先。
 */
object LlmRetryPolicy {

    /** 总尝试 = 1 次首发 + [MAX_RETRIES] 次重试。 */
    const val MAX_RETRIES = 3
    private const val BACKOFF_BASE_MS = 1_000L
    private const val BACKOFF_CAP_MS = 30_000L

    sealed class Decision {
        object Stop : Decision()
        data class Retry(val delayMs: Long) : Decision()
    }

    /** streamOnce 把 [com.mine.minechat.core.model.ChatStreamEvent.Failed] 转成这个异常抛出（携带状态码，供分类）。 */
    class LlmRequestFailed(val statusCode: Int?, val retryAfterMs: Long?, message: String) : RuntimeException(message)

    /** 分类：给异常与「本轮是否已发出内容」，判停或判重试。 */
    fun classify(e: Throwable, emittedContent: Boolean, retriesSoFar: Int): Decision {
        if (emittedContent || retriesSoFar >= MAX_RETRIES) return Decision.Stop
        return when (e) {
            is LlmRequestFailed -> classifyByStatus(e.statusCode, e.message, e.retryAfterMs, retriesSoFar)
            // 网络瞬断（connection closed/reset/timeout）：OkHttp 的 IOException 从网络层穿透上来 = 瞬态
            is IOException -> Decision.Retry(backoff(retriesSoFar, null))
            else -> Decision.Stop // 未知异常不赌——保守停
        }
    }

    private fun classifyByStatus(code: Int?, message: String?, retryAfterMs: Long?, retriesSoFar: Int): Decision = when {
        // 没钱/密钥错/没权限/请求体错/模型不存在——重试同样错
        code == 400 || code == 401 || code == 402 || code == 403 || code == 404 || code == 422 -> Decision.Stop
        // 限流/网关/服务端瞬态
        code == 408 || code == 429 || code == 500 || code == 502 || code == 503 || code == 504 ->
            Decision.Retry(backoff(retriesSoFar, retryAfterMs))
        // 协议/载荷层失败（无状态码）：按瞬态关键词保守判重试，其余停
        code == null && isTransientMessage(message) -> Decision.Retry(backoff(retriesSoFar, null))
        else -> Decision.Stop
    }

    /** 无状态码时的瞬态关键词（协议层/服务商载荷层的连接类失败）。 */
    private fun isTransientMessage(message: String?): Boolean {
        val m = message ?: return false
        return listOf("connection", "timeout", "timed out", "reset", "unavailable", "overloaded", "eof", "提前断开")
            .any { m.contains(it, ignoreCase = true) }
    }

    /** 指数退避：1s × 2^n + 70%~130% 抖动；Retry-After 在场时取 max(指数, Retry-After)；均受上限约束。 */
    private fun backoff(retriesSoFar: Int, retryAfterMs: Long?): Long {
        val exp = min(BACKOFF_BASE_MS shl retriesSoFar, BACKOFF_CAP_MS)
        val raw = maxOf(exp, retryAfterMs ?: 0L)
        val jitter = raw * (70 + Random.nextInt(61)) / 100
        return min(jitter, maxOf(BACKOFF_CAP_MS, retryAfterMs ?: 0L))
    }
}

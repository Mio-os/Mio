package com.mine.minechat.core.agent.runtime

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

// LLM 请求重试策略测试：分类（停/重试）与退避梯度。
class LlmRetryPolicyTest {

    // ---- 分类：直接停止 ----

    @Test
    fun `402 没钱立即停`() {
        val d = LlmRetryPolicy.classify(LlmRetryPolicy.LlmRequestFailed(402, null, "quota"), emittedContent = false, retriesSoFar = 0)
        assertEquals(LlmRetryPolicy.Decision.Stop, d)
    }

    @Test
    fun `401 密钥错立即停`() {
        val d = LlmRetryPolicy.classify(LlmRetryPolicy.LlmRequestFailed(401, null, "bad key"), emittedContent = false, retriesSoFar = 0)
        assertEquals(LlmRetryPolicy.Decision.Stop, d)
    }

    @Test
    fun `400 请求体错立即停`() {
        val d = LlmRetryPolicy.classify(LlmRetryPolicy.LlmRequestFailed(400, null, "bad request"), emittedContent = false, retriesSoFar = 0)
        assertEquals(LlmRetryPolicy.Decision.Stop, d)
    }

    // ---- 分类：梯度重试 ----

    @Test
    fun `429 限流梯度重试`() {
        val d = LlmRetryPolicy.classify(LlmRetryPolicy.LlmRequestFailed(429, null, "rate limited"), emittedContent = false, retriesSoFar = 0)
        assertTrue(d is LlmRetryPolicy.Decision.Retry)
    }

    @Test
    fun `503 网关错梯度重试`() {
        val d = LlmRetryPolicy.classify(LlmRetryPolicy.LlmRequestFailed(503, null, "unavailable"), emittedContent = false, retriesSoFar = 0)
        assertTrue(d is LlmRetryPolicy.Decision.Retry)
    }

    @Test
    fun `IOException 网络瞬断梯度重试`() {
        val d = LlmRetryPolicy.classify(IOException("connection closed"), emittedContent = false, retriesSoFar = 0)
        assertTrue(d is LlmRetryPolicy.Decision.Retry)
    }

    // ---- 安全边界 ----

    @Test
    fun `已发出内容一律不重试`() {
        val d = LlmRetryPolicy.classify(LlmRetryPolicy.LlmRequestFailed(429, null, "rate"), emittedContent = true, retriesSoFar = 0)
        assertEquals(LlmRetryPolicy.Decision.Stop, d)
    }

    @Test
    fun `超次数上限停`() {
        val d = LlmRetryPolicy.classify(LlmRetryPolicy.LlmRequestFailed(503, null, "x"), emittedContent = false, retriesSoFar = LlmRetryPolicy.MAX_RETRIES)
        assertEquals(LlmRetryPolicy.Decision.Stop, d)
    }

    @Test
    fun `未知异常保守停`() {
        val d = LlmRetryPolicy.classify(RuntimeException("weird"), emittedContent = false, retriesSoFar = 0)
        assertEquals(LlmRetryPolicy.Decision.Stop, d)
    }

    @Test
    fun `无状态码的非瞬态消息停`() {
        val d = LlmRetryPolicy.classify(LlmRetryPolicy.LlmRequestFailed(null, null, "内容被拦截"), emittedContent = false, retriesSoFar = 0)
        assertEquals(LlmRetryPolicy.Decision.Stop, d)
    }

    @Test
    fun `无状态码的瞬态消息重试`() {
        val d = LlmRetryPolicy.classify(LlmRetryPolicy.LlmRequestFailed(null, null, "连接提前断开"), emittedContent = false, retriesSoFar = 0)
        assertTrue(d is LlmRetryPolicy.Decision.Retry)
    }

    // ---- 退避梯度 ----

    @Test
    fun `退避梯度递增`() {
        val d0 = LlmRetryPolicy.classify(LlmRetryPolicy.LlmRequestFailed(429, null, "r"), false, 0) as LlmRetryPolicy.Decision.Retry
        val d1 = LlmRetryPolicy.classify(LlmRetryPolicy.LlmRequestFailed(429, null, "r"), false, 1) as LlmRetryPolicy.Decision.Retry
        val d2 = LlmRetryPolicy.classify(LlmRetryPolicy.LlmRequestFailed(429, null, "r"), false, 2) as LlmRetryPolicy.Decision.Retry
        assertTrue(d0.delayMs in 700..1300) // 1s ±30% 抖动
        assertTrue(d1.delayMs in 1400..2600) // 2s ±30%
        assertTrue(d2.delayMs in 2800..5200) // 4s ±30%
    }

    @Test
    fun `Retry-After 头优先于指数退避`() {
        val d = LlmRetryPolicy.classify(LlmRetryPolicy.LlmRequestFailed(429, 10_000, "r"), false, 0) as LlmRetryPolicy.Decision.Retry
        assertTrue(d.delayMs >= 7000) // 至少 10s 的 70%
    }

    // ---- 重试原因（UI 转圈旁的可见性文案原料）----

    @Test
    fun `重试原因按异常见给`() {
        assertEquals("429 请求过频", LlmRetryPolicy.reasonOf(LlmRetryPolicy.LlmRequestFailed(429, null, "rate")))
        assertEquals("408 请求超时", LlmRetryPolicy.reasonOf(LlmRetryPolicy.LlmRequestFailed(408, null, "timeout")))
        assertEquals("服务端错误 503", LlmRetryPolicy.reasonOf(LlmRetryPolicy.LlmRequestFailed(503, null, "unavailable")))
        assertEquals("网络瞬断", LlmRetryPolicy.reasonOf(LlmRetryPolicy.LlmRequestFailed(null, null, "连接提前断开")))
    }

    @Test
    fun `网络族原因按最具体的那档给`() {
        assertEquals("请求超时", LlmRetryPolicy.reasonOf(java.net.SocketTimeoutException("timeout")))
        assertEquals("请求超时", LlmRetryPolicy.reasonOf(java.io.InterruptedIOException("timeout")))
        assertEquals("无法连接服务器", LlmRetryPolicy.reasonOf(java.net.UnknownHostException("host")))
        assertEquals("无法连接服务器", LlmRetryPolicy.reasonOf(java.net.ConnectException("refused")))
        assertEquals("网络断开", LlmRetryPolicy.reasonOf(IOException("connection reset")))
    }
}

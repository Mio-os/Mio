package com.mine.mio.core.agent.runtime

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.GenerationStatsCollector
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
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

    // ---- M03: 529 + x-should-retry + 429 enforced_spend_limit_reached ----

    @Test
    fun `529 服务过载按 Retry-After 梯度重试且返回专属原因`() {
        val err = LlmRetryPolicy.LlmRequestFailed(529, 8_000L, "overloaded")
        val d = LlmRetryPolicy.classify(err, emittedContent = false, retriesSoFar = 0)
        assertTrue(d is LlmRetryPolicy.Decision.Retry)
        assertTrue((d as LlmRetryPolicy.Decision.Retry).delayMs >= 5_600L)
        assertEquals("529 服务过载", LlmRetryPolicy.reasonOf(err))
    }

    @Test
    fun `529 与 429 与 500 携带 shouldRetry false 时硬短路停止重试`() {
        for (code in listOf(529, 429, 500, 503)) {
            val d = LlmRetryPolicy.classify(
                LlmRetryPolicy.LlmRequestFailed(code, 5_000L, "transient", shouldRetry = false),
                emittedContent = false,
                retriesSoFar = 0,
            )
            assertEquals(LlmRetryPolicy.Decision.Stop, d, "status=$code with shouldRetry=false must Stop")
        }
    }

    @Test
    fun `429 enforced_spend_limit_reached 在 errorBody 或 message 中均硬短路即使 shouldRetry 为 true`() {
        val inBody = LlmRetryPolicy.LlmRequestFailed(
            statusCode = 429,
            retryAfterMs = 2_000L,
            message = "触发限流（429）",
            shouldRetry = true,
            errorBody = """{"error":{"type":"enforced_spend_limit_reached","message":"Spend cap"}}""",
        )
        assertEquals(LlmRetryPolicy.Decision.Stop, LlmRetryPolicy.classify(inBody, emittedContent = false, retriesSoFar = 0))

        val inMessage = LlmRetryPolicy.LlmRequestFailed(
            statusCode = 429,
            retryAfterMs = null,
            message = "ENFORCED_SPEND_LIMIT_REACHED",
            shouldRetry = true,
            errorBody = null,
        )
        assertEquals(LlmRetryPolicy.Decision.Stop, LlmRetryPolicy.classify(inMessage, emittedContent = false, retriesSoFar = 0))
    }

    @Test
    fun `shouldRetry true 放行非常规状态码重试但仍受 emittedContent 和上限约束`() {
        val err = LlmRetryPolicy.LlmRequestFailed(409, 4_000L, "conflict", shouldRetry = true)
        val retry = LlmRetryPolicy.classify(err, emittedContent = false, retriesSoFar = 0)
        assertTrue(retry is LlmRetryPolicy.Decision.Retry)
        assertTrue((retry as LlmRetryPolicy.Decision.Retry).delayMs >= 2_800L)
        assertEquals(LlmRetryPolicy.Decision.Stop, LlmRetryPolicy.classify(err, emittedContent = true, retriesSoFar = 0))
        assertEquals(
            LlmRetryPolicy.Decision.Stop,
            LlmRetryPolicy.classify(err, emittedContent = false, retriesSoFar = LlmRetryPolicy.MAX_RETRIES),
        )
    }

    @Test
    fun `RoundStreamApplier 将 ChatStreamEvent_Failed 的 shouldRetry 与 errorBody 完整透传到 LlmRequestFailed`() {
        val applier = RoundStreamApplier(
            parts = mutableListOf<ChatMessagePart>(),
            stats = GenerationStatsCollector(),
            onDelta = NoopPartsDelta,
            streamListener = object : AgentLoopListener {},
            onContent = {},
        )
        val ex = assertThrows(LlmRetryPolicy.LlmRequestFailed::class.java) {
            applier.apply(
                ChatStreamEvent.Failed(
                    message = "触发限流（429）",
                    statusCode = 429,
                    retryAfterMs = 3_000L,
                    shouldRetry = false,
                    errorBody = """{"error":{"type":"enforced_spend_limit_reached"}}""",
                ),
            )
        }
        assertEquals(429, ex.statusCode)
        assertEquals(3_000L, ex.retryAfterMs)
        assertEquals(false, ex.shouldRetry)
        assertEquals("""{"error":{"type":"enforced_spend_limit_reached"}}""", ex.errorBody)
        assertEquals(LlmRetryPolicy.Decision.Stop, LlmRetryPolicy.classify(ex, emittedContent = false, retriesSoFar = 0))

        // 无状态码且消息含瞬态关键词（如 connection），只要 shouldRetry=false（如不支持 WebSocket 传输）仍确定性 Stop
        val wsEx = assertThrows(LlmRetryPolicy.LlmRequestFailed::class.java) {
            applier.apply(
                ChatStreamEvent.Failed(
                    message = "当前运行时不支持 WebSocket connection（transport=web_socket）",
                    statusCode = null,
                    shouldRetry = false,
                ),
            )
        }
        assertEquals(false, wsEx.shouldRetry)
        assertEquals(LlmRetryPolicy.Decision.Stop, LlmRetryPolicy.classify(wsEx, emittedContent = false, retriesSoFar = 0))
    }

    @Test
    fun `超大 Retry-After 经 70 到 130 抖动计算绝不发生 Long 溢出变为负数`() {
        val extremes = listOf(Long.MAX_VALUE, Long.MAX_VALUE - 7L, (Long.MAX_VALUE / 100L - 1L) * 100L + 99L)
        for (retryAfter in extremes) {
            repeat(100) {
                val decision = LlmRetryPolicy.classify(
                    LlmRetryPolicy.LlmRequestFailed(429, retryAfter, "rate limited"),
                    emittedContent = false,
                    retriesSoFar = 0,
                )
                assertTrue(decision is LlmRetryPolicy.Decision.Retry)
                val delayMs = (decision as LlmRetryPolicy.Decision.Retry).delayMs
                assertTrue(delayMs > 0L && delayMs <= retryAfter, "overflowed delayMs=$delayMs for retryAfter=$retryAfter")
            }
        }
    }
}

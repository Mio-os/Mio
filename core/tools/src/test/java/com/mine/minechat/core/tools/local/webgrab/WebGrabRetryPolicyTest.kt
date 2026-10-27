package com.mine.minechat.core.tools.local.webgrab

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [WebGrabRetryPolicy] 契约测试（反爬重试，纯 Kotlin）：
 * 钉死四条边界——正常页不重试、拒绝态只重试一次、重试前先取站点根、预热页状态不污染目标页。
 */
class WebGrabRetryPolicyTest {

    private fun policy(url: String = "https://18mh.net/novel/detail/7884") = WebGrabRetryPolicy(url)

    @Test
    fun `正常页面不重试`() {
        val p = policy()
        assertEquals(WebGrabRetryPolicy.Action.Proceed, p.decide())
        p.onMainFrameStatus(200)
        assertEquals(WebGrabRetryPolicy.Action.Proceed, p.decide())
        assertFalse(p.warmUpRetried)
    }

    @Test
    fun `首次 429 判定预热重试并给出站点根`() {
        val p = policy()
        p.onMainFrameStatus(429)
        val action = p.decide()
        assertTrue(action is WebGrabRetryPolicy.Action.WarmUpRetry)
        assertEquals("https://18mh.net/", (action as WebGrabRetryPolicy.Action.WarmUpRetry).origin)
        assertTrue(p.warmUpRetried, "重试额度已用掉")
        assertTrue(p.warmingUp, "进入预热态")
        assertEquals(0, p.mainFrameStatus, "预热期间状态复位")
    }

    @Test
    fun `403 与 503 同样触发预热重试`() {
        listOf(403, 503).forEach { status ->
            val p = policy()
            p.onMainFrameStatus(status)
            assertTrue(p.decide() is WebGrabRetryPolicy.Action.WarmUpRetry, "$status 应重试")
        }
    }

    @Test
    fun `第二次仍被拒就如实报错不再重试`() {
        val p = policy()
        p.onMainFrameStatus(429)
        assertTrue(p.decide() is WebGrabRetryPolicy.Action.WarmUpRetry)
        p.onWarmUpFinished()
        p.onMainFrameStatus(429)
        val action = p.decide()
        assertTrue(action is WebGrabRetryPolicy.Action.Fail, "只重试一次")
        assertTrue((action as WebGrabRetryPolicy.Action.Fail).message.contains("429"))
    }

    @Test
    fun `404 与 500 不重试直接放行`() {
        listOf(404, 500).forEach { status ->
            val p = policy()
            p.onMainFrameStatus(status)
            assertEquals(WebGrabRetryPolicy.Action.Proceed, p.decide(), "$status 不该触发重试")
            assertFalse(p.warmUpRetried)
        }
    }

    @Test
    fun `预热完成复位状态供第二轮判断`() {
        val p = policy()
        p.onMainFrameStatus(429)
        p.decide()
        assertTrue(p.warmingUp)
        p.onWarmUpFinished()
        assertFalse(p.warmingUp)
        assertEquals(0, p.mainFrameStatus)
        // 预热后拿到正常页 ⇒ 正常抓取
        p.onMainFrameStatus(200)
        assertEquals(WebGrabRetryPolicy.Action.Proceed, p.decide())
    }

    @Test
    fun `取不出站点根时直接报错不重试`() {
        val p = WebGrabRetryPolicy("weird-url")
        p.onMainFrameStatus(429)
        val action = p.decide()
        assertTrue(action is WebGrabRetryPolicy.Action.Fail)
        assertTrue((action as WebGrabRetryPolicy.Action.Fail).message.contains("429"))
    }
}

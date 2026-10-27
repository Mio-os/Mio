package com.mine.minechat.core.tools.local.webgrab

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [WebGrabHeaders] 契约测试（反爬面，纯 Kotlin）：
 * 真机实证「自带浏览器能开、只有本工具 429」⇒ 钉死三件事——
 * UA 必须是系统真值（只剥 `; wv`，**绝不伪造版本号**）、主文档带 Referer/Accept-Language、
 * 拒绝态（429/403/503）必须被识别成「不是正文」。
 */
class WebGrabHeadersTest {

    // ════════════════════════════════════════════
    //  UA
    // ════════════════════════════════════════════

    @Test
    fun `UA 只剥 wv 标记不改版本号`() {
        val real = "Mozilla/5.0 (Linux; Android 16; RMX3823 Build/BP2A; wv) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Version/4.0 Chrome/153.0.8010.36 Mobile Safari/537.36"
        val out = WebGrabHeaders.normalizeUserAgent(real)
        assertFalse(out.contains("; wv"), "wv 标记必须剥掉")
        assertTrue(out.contains("Chrome/153.0.8010.36"), "版本号必须是真实值，不得改动")
        assertTrue(out.contains("RMX3823"), "机型必须保留")
    }

    @Test
    fun `不带 wv 的 UA 原样返回`() {
        val ua = "Mozilla/5.0 (Linux; Android 16; RMX3823) AppleWebKit/537.36 Chrome/153.0.0.0 Mobile"
        assertEquals(ua, WebGrabHeaders.normalizeUserAgent(ua))
    }

    @Test
    fun `空 UA 不炸`() {
        assertEquals("", WebGrabHeaders.normalizeUserAgent(""))
        assertEquals("", WebGrabHeaders.normalizeUserAgent("   "))
    }

    // ════════════════════════════════════════════
    //  站点根 / 请求头
    // ════════════════════════════════════════════

    @Test
    fun `站点根带端口与协议`() {
        assertEquals("https://18mh.net/", WebGrabHeaders.originOf("https://18mh.net/novel/detail/7884"))
        assertEquals("http://127.0.0.1:8765/", WebGrabHeaders.originOf("http://127.0.0.1:8765/big"))
        assertEquals("https://a.com/", WebGrabHeaders.originOf("https://a.com"))
        assertEquals("https://a.com/", WebGrabHeaders.originOf("https://a.com?x=1"))
    }

    @Test
    fun `非 http 地址取不出站点根`() {
        assertNull(WebGrabHeaders.originOf("file:///etc/passwd"))
        assertNull(WebGrabHeaders.originOf("https://"))
    }

    @Test
    fun `目标页头带语言与站点根 Referer`() {
        val h = WebGrabHeaders.headersFor("https://18mh.net/novel/detail/7884")
        assertEquals(WebGrabHeaders.ACCEPT_LANGUAGE, h["Accept-Language"])
        assertEquals("https://18mh.net/", h["Referer"])
    }

    @Test
    fun `预热头只带语言不带 Referer`() {
        val h = WebGrabHeaders.warmUpHeaders()
        assertEquals(WebGrabHeaders.ACCEPT_LANGUAGE, h["Accept-Language"])
        assertNull(h["Referer"], "预热 = 地址栏首次进入，不能带 Referer")
    }

    @Test
    fun `取不出站点根时不带 Referer 但仍带语言`() {
        val h = WebGrabHeaders.headersFor("weird-url")
        assertNull(h["Referer"])
        assertEquals(WebGrabHeaders.ACCEPT_LANGUAGE, h["Accept-Language"])
    }

    // ════════════════════════════════════════════
    //  拒绝态识别
    // ════════════════════════════════════════════

    @Test
    fun `429 403 503 属于拒绝态并可重试`() {
        listOf(429, 403, 503).forEach { s ->
            assertTrue(WebGrabHeaders.isRejected(s), "$s 应判拒绝")
            assertTrue(WebGrabHeaders.shouldWarmUpRetry(s), "$s 应可预热重试")
        }
    }

    @Test
    fun `正常与普通错误不属于拒绝态`() {
        listOf(0, 200, 204, 301, 302, 404, 500).forEach { s ->
            assertFalse(WebGrabHeaders.isRejected(s), "$s 不该判拒绝")
            assertFalse(WebGrabHeaders.shouldWarmUpRetry(s), "$s 重试无意义")
        }
    }

    @Test
    fun `拒绝说明能点出状态与原因`() {
        assertTrue(WebGrabHeaders.rejectionHint(429).contains("429"))
        assertTrue(WebGrabHeaders.rejectionHint(429).contains("限流"))
        assertTrue(WebGrabHeaders.rejectionHint(403).contains("反爬"))
        assertTrue(WebGrabHeaders.rejectionHint(503).contains("盾墙"))
        assertTrue(WebGrabHeaders.rejectionHint(418).contains("418"))
    }
}

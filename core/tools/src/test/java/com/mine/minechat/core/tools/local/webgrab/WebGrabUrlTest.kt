package com.mine.minechat.core.tools.local.webgrab

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 地址规范化契约：只认 http/https（`file:` / `content:` / `javascript:` 必须拒），
 * 无协议自动补 `https://`——这是进 WebView 之前的唯一一道地址闸门。
 */
class WebGrabUrlTest {

    @Test
    fun `无协议补 https`() {
        assertEquals("https://example.com", WebGrabUrl.normalize("example.com"))
        assertEquals("https://www.google.com/search?q=测试", WebGrabUrl.normalize("  www.google.com/search?q=测试 "))
    }

    @Test
    fun `http 与 https 原样保留`() {
        assertEquals("http://127.0.0.1:8765/big", WebGrabUrl.normalize("http://127.0.0.1:8765/big"))
        assertEquals("https://a.com/x", WebGrabUrl.normalize("HTTPS://a.com/x"))
    }

    @Test
    fun `非 http 协议一律拒绝`() {
        assertNull(WebGrabUrl.normalize("file:///etc/passwd"))
        assertNull(WebGrabUrl.normalize("content://com.x/y"))
        assertNull(WebGrabUrl.normalize("javascript:alert(1)"))
        assertNull(WebGrabUrl.normalize("data:text/html,x"))
    }

    @Test
    fun `空与纯协议头拒绝`() {
        assertNull(WebGrabUrl.normalize(""))
        assertNull(WebGrabUrl.normalize("   "))
        assertNull(WebGrabUrl.normalize("https://"))
    }

    @Test
    fun `补协议后长度校验不被绕过`() {
        assertTrue(WebGrabUrl.normalize("ab")!!.startsWith("https://"))
    }
}

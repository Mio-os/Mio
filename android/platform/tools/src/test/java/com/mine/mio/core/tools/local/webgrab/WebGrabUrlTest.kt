package com.mine.mio.core.tools.local.webgrab

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 地址规范化契约：只认 http/https，无协议自动补 https（进 WebView 前的地址闸门）。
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

    @Test
    fun `checkUrlLexical 零 DNS 放行公网域名并拦截回环私网 NAT64 凭据与区域标识`() {
        // 公网域名与公网字面量 IP、TUN Fake-IP 均在不触发 DNS 的前提下放行
        assertNull(WebGrabSsrfGuard.checkUrlLexical("https://example.com/path?q=1"))
        assertNull(WebGrabSsrfGuard.checkUrlLexical("https://1.1.1.1/"))
        assertNull(WebGrabSsrfGuard.checkUrlLexical("http://198.18.0.1/proxy"))

        // 危险协议、userinfo、IPv6 zone ID、本地/元数据域名、回环/私网/IMDS/NAT64/6to4/整数/八进制/十六进制 IP 全部零 DNS 拦截
        val blocked = listOf(
            "file:///etc/passwd",
            "javascript:alert(1)",
            "https://user:pass@example.com/",
            "http://localhost/admin",
            "http://metadata.google.internal/computeMetadata/v1/",
            "http://127.0.0.1:8080/",
            "http://169.254.169.254/latest/meta-data/",
            "http://10.0.0.1/",
            "http://2130706433/",
            "http://0x7f000001/",
            "http://0177.0.0.1/",
            "http://[::1]/",
            "http://[::ffff:127.0.0.1]/",
            "http://[64:ff9b::169.254.169.254]/",
            "http://[2002:7f00:0001::]/",
            "http://[fe80::1%25eth0]/",
        )
        for (url in blocked) {
            assertNotNull(WebGrabSsrfGuard.checkUrlLexical(url), "expected lexical SSRF block for $url")
        }
    }
}

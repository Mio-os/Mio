package com.mine.mio.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// HttpUrlValidation 正反例回归（对齐 Rust mio-llm/src/url_validate.rs 与 Desktop shared/validation.ts）。
class HttpUrlValidationTest {

    @Test
    fun `正例：接受合法边界 HTTP 与 HTTPS 地址`() {
        val validUrls = listOf(
            "  https://api.openai.com/v1  ",
            "http://127.0.0.1:8080/v1",
            "http://localhost:3100/mcp",
            "http://[::1]:18080/v1",
            "http://[::1]/v1",
            "HTTP://127.0.0.1:8080/v1",
            "HTTPS://api.openai.com/v1",
            "https://old",
            "http://127.0.0.1:1/v1",
            "http://127.0.0.1:65535/v1",
            "https://example.com:443/v1?x=1#frag",
        )
        for (url in validUrls) {
            assertNull(validateHttpUrl(url, "Base URL"), "expected valid URL: $url")
            assertNull(validateOptionalHttpUrl(url, "Base URL"), "expected valid optional URL: $url")
        }
        assertNull(validateOptionalHttpUrl("", "Base URL"))
        assertNull(validateOptionalHttpUrl("   ", "Base URL"))
    }

    @Test
    fun `反例：精确中文报错对齐 Rust 与桌面端且防 java net URI 相对路径误判`() {
        assertEquals("请填写 Base URL", validateHttpUrl("", "Base URL"))
        assertEquals("请填写 Base URL", validateHttpUrl("   ", "Base URL"))

        assertEquals(
            "Base URL 格式无效：不能包含空格或换行",
            validateHttpUrl("https://api.openai.com/v1 bad", "Base URL"),
        )
        assertEquals(
            "Base URL 格式无效：不能包含空格或换行",
            validateHttpUrl("https://a b.com/v1", "Base URL"),
        )
        assertEquals(
            "Base URL 格式无效：不能包含空格或换行",
            validateHttpUrl("https://api.openai.com/\nv1", "Base URL"),
        )

        // 关键反例：java.net.URI("not-a-valid-url") 不抛异常且 scheme == null，必须命中完整地址文案而非 null:// 或缺少主机名
        assertEquals(
            "Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            validateHttpUrl("not-a-valid-url", "Base URL"),
        )
        assertEquals(
            "Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            validateHttpUrl("bad-url", "Base URL"),
        )

        assertEquals(
            "Base URL 格式无效：仅支持 http:// 或 https:// 协议（当前为 ftp://）",
            validateHttpUrl("ftp://example.com/v1", "Base URL"),
        )
        assertEquals(
            "Base URL 格式无效：仅支持 http:// 或 https:// 协议（当前为 ws://）",
            validateHttpUrl("ws://127.0.0.1:8080", "Base URL"),
        )

        for (missingHost in listOf("http://", "https://", "http://:8080", "http:///v1", "http:foo")) {
            val err = validateHttpUrl(missingHost, "Base URL")
            assertNotNull(err, "expected error for $missingHost")
            assertTrue(err!!.startsWith("Base URL 格式无效："), "unexpected error for $missingHost: $err")
        }
        assertEquals(
            "Base URL 格式无效：缺少有效的主机名",
            validateHttpUrl("http://:8080", "Base URL"),
        )
        assertEquals(
            "Base URL 格式无效：缺少有效的主机名",
            validateHttpUrl("http:///v1", "Base URL"),
        )

        for (badPort in listOf(
            "http://127.0.0.1:0/v1",
            "http://127.0.0.1:65536/v1",
            "http://127.0.0.1:99999/v1",
            "http://[::1]:0/v1",
            "http://[::1]:99999/v1",
        )) {
            val err = validateHttpUrl(badPort, "Base URL")
            assertNotNull(err, "expected invalid port error for $badPort")
            assertTrue(err!!.startsWith("Base URL 格式无效："), "unexpected error for $badPort: $err")
        }

        // 可选 URL 对非空非法值同样拦截
        assertEquals(
            "Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            validateOptionalHttpUrl("not-a-valid-url", "Base URL"),
        )
    }
}

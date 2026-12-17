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

        // 危险协议、控制字符与未转义引号/反斜杠必拒收（BUG-0022）
        for (dangerous in listOf(
            "javascript:alert(1)",
            "  JAVASCRIPT:alert(1) ",
            "file:///etc/passwd",
            "data:text/html,<script>alert(1)</script>",
            "vbscript:msgbox(1)",
            "intent://scan",
            "content://com.android.contacts/data",
            "https://example.com/\u0000evil",
            "https://example.com/\u0007",
            "\nhttps://example.com",
            "https://example.com/\"--gpu-launcher=calc",
            "https://example.com\\evil",
        )) {
            val err = validateHttpUrl(dangerous, "url")
            assertNotNull(err, "expected dangerous URL rejected: $dangerous")
            assertTrue(err!!.startsWith("url 格式无效："), "unexpected error for $dangerous: $err")
        }
    }

    @Test
    fun `validateWebSearchInstanceUrl 正反例边界对齐 Rust 与桌面端`() {
        // 正例：SEARXNG 合法边界
        for (url in listOf(
            "  https://searx.example.com  ",
            "http://127.0.0.1:8080",
            "http://localhost:8080/search",
            "http://[::1]:8080",
        )) {
            assertNull(validateWebSearchInstanceUrl(WebSearchEngine.SEARXNG, url), "expected valid SEARXNG URL: $url")
        }
        // 正例：非 SEARXNG 允许空串或合法自定义 URL
        for (engine in listOf(WebSearchEngine.ZHIPU, WebSearchEngine.BRAVE, WebSearchEngine.EXA, WebSearchEngine.DEEPSEEK)) {
            assertNull(validateWebSearchInstanceUrl(engine, ""))
            assertNull(validateWebSearchInstanceUrl(engine, "   "))
            assertNull(validateWebSearchInstanceUrl(engine, "  https://proxy.example.com/search  "))
        }

        // 反例：SEARXNG 空串/非法格式/非法协议/含空格
        assertEquals("请填写 SearXNG 实例地址", validateWebSearchInstanceUrl(WebSearchEngine.SEARXNG, ""))
        assertEquals("请填写 SearXNG 实例地址", validateWebSearchInstanceUrl(WebSearchEngine.SEARXNG, "   "))
        assertEquals(
            "SearXNG 实例地址 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            validateWebSearchInstanceUrl(WebSearchEngine.SEARXNG, "invalid-url"),
        )
        assertEquals(
            "SearXNG 实例地址 格式无效：仅支持 http:// 或 https:// 协议（当前为 ftp://）",
            validateWebSearchInstanceUrl(WebSearchEngine.SEARXNG, "ftp://searx.example.com"),
        )
        assertEquals(
            "SearXNG 实例地址 格式无效：不能包含空格或换行",
            validateWebSearchInstanceUrl(WebSearchEngine.SEARXNG, "https://a b.com"),
        )
        assertTrue(validateWebSearchInstanceUrl(WebSearchEngine.SEARXNG, "http://")!!.startsWith("SearXNG 实例地址 格式无效："))

        // 反例：非 SEARXNG 引擎传入非空非法 URL
        for (engine in listOf(WebSearchEngine.ZHIPU, WebSearchEngine.BRAVE, WebSearchEngine.EXA, WebSearchEngine.DEEPSEEK)) {
            assertEquals(
                "搜索引擎实例地址 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
                validateWebSearchInstanceUrl(engine, "invalid-url"),
            )
        }
    }

    @Test
    fun `validateHttpUrl MCP 服务 URL 正反例边界对齐 Rust 与桌面端`() {
        val label = "MCP 服务 URL"
        // 正例：合法 HTTP/HTTPS 边界地址（含首尾空白、本地端口、IPv6、查询串、大写协议）
        for (url in listOf(
            "http://127.0.0.1:3100/mcp",
            "https://mcp.example.com/mcp",
            "  https://mcp.example.com/sse  ",
            "http://localhost:8080/mcp",
            "http://[::1]:3100/mcp",
            "HTTP://127.0.0.1:3100/mcp",
            "HTTPS://mcp.example.com:443/mcp?token=1",
        )) {
            assertNull(validateHttpUrl(url, label), "expected valid MCP URL: $url")
        }

        // 反例：空白、非法协议、缺协议、含空格/换行、缺主机名、非法端口
        assertEquals("请填写 MCP 服务 URL", validateHttpUrl("", label))
        assertEquals("请填写 MCP 服务 URL", validateHttpUrl("   ", label))
        assertEquals(
            "MCP 服务 URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            validateHttpUrl("invalid-url", label),
        )
        assertEquals(
            "MCP 服务 URL 格式无效：仅支持 http:// 或 https:// 协议（当前为 ftp://）",
            validateHttpUrl("ftp://mcp.example.com/mcp", label),
        )
        assertEquals(
            "MCP 服务 URL 格式无效：仅支持 http:// 或 https:// 协议（当前为 ws://）",
            validateHttpUrl("ws://127.0.0.1:3100/mcp", label),
        )
        assertEquals(
            "MCP 服务 URL 格式无效：不能包含空格或换行",
            validateHttpUrl("http://bad host/mcp", label),
        )
        assertEquals(
            "MCP 服务 URL 格式无效：不能包含空格或换行",
            validateHttpUrl("https://mcp.example.com/\nmcp", label),
        )
        assertEquals(
            "MCP 服务 URL 格式无效：缺少有效的主机名",
            validateHttpUrl("http://:3100", label),
        )
        assertEquals(
            "MCP 服务 URL 格式无效：缺少有效的主机名",
            validateHttpUrl("http:///mcp", label),
        )
        for (bad in listOf("http://", "https://", "http://127.0.0.1:0/mcp", "http://127.0.0.1:65536/mcp")) {
            val err = validateHttpUrl(bad, label)
            assertNotNull(err, "expected error for $bad")
            assertTrue(err!!.startsWith("MCP 服务 URL 格式无效："), "unexpected error for $bad: $err")
        }
    }
}

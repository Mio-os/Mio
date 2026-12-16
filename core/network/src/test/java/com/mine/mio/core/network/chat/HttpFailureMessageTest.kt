package com.mine.mio.core.network.chat

import com.mine.mio.core.network.transport.HttpFailure
import com.mine.mio.core.network.videogen.extractVideoErrorDetail
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// HttpFailure 单测：状态码中文映射 + extractErrorDetail / format 正反例边界（1:1 对齐 Rust mio_llm）
class HttpFailureMessageTest {

    @Test
    fun `认证与权限状态码映射专属文案`() {
        assertTrue(httpFailureMessage(401).contains("认证失败"))
        assertTrue(httpFailureMessage(403).contains("无访问权限"))
        assertTrue(httpFailureMessage(404).contains("接口不存在"))
    }

    @Test
    fun `限流与服务端错误映射专属文案`() {
        assertTrue(httpFailureMessage(429).contains("触发限流"))
        assertTrue(httpFailureMessage(500).contains("服务端错误"))
        assertTrue(httpFailureMessage(503).contains("服务端错误"))
    }

    @Test
    fun `其余状态码回退请求失败并保留状态码`() {
        assertEquals("请求失败（418）", httpFailureMessage(418))
    }

    @Test
    fun `正例：提取所有规范 JSON 错误字段与单行纯文本并按 240 字符截断`() {
        val cases = listOf(
            """{"error":{"message":"Injected Mock HTTP 500 on /v1/models","type":"mock_fault"}}""" to
                "Injected Mock HTTP 500 on /v1/models",
            """[{"error":{"code":429,"message":"Gemini array quota exceeded"}}]""" to
                "Gemini array quota exceeded",
            """{"error":{"detail":"nested detail err"}}""" to "nested detail err",
            """{"error":{"msg":"nested msg err"}}""" to "nested msg err",
            """{"error":{"error_description":"nested oauth err"}}""" to "nested oauth err",
            """{"message":"top message err"}""" to "top message err",
            """{"detail":"fastapi detail err"}""" to "fastapi detail err",
            """{"detail":[{"loc":["body","model"],"msg":"field required","type":"value_error.missing"}]}""" to "field required",
            """{"error":"invalid_client","error_description":"Client auth failed"}""" to "Client auth failed",
            """{"error_msg":"vendor error_msg"}""" to "vendor error_msg",
            """{"msg":"vendor msg"}""" to "vendor msg",
            """{"error":"rate_limit_exceeded"}""" to "rate_limit_exceeded",
            "  Upstream overloaded \n\n  please retry  " to "Upstream overloaded please retry",
            "Unauthorized" to "Unauthorized",
            "[ERROR] upstream overloaded" to "[ERROR] upstream overloaded",
        )
        for ((raw, expected) in cases) {
            assertEquals(expected, HttpFailure.extractErrorDetail(raw), "raw=$raw")
        }

        val longPlain = "a".repeat(260)
        val truncated = HttpFailure.extractErrorDetail(longPlain)
        assertEquals(241, truncated?.length)
        assertTrue(truncated?.endsWith("…") == true)
    }

    @Test
    fun `反例：拒绝 HTML 与 XML 页面、无可读字段 JSON 与截断 JSON`() {
        val forbidden = listOf(
            null,
            "",
            "   \n\t  ",
            "<!DOCTYPE html><html><body>502 Bad Gateway</body></html>",
            "<!doctype   html><title>Error</title>",
            "<html><head><title>500</title></head><body>Oops</body></html>",
            "<head><title>Bad Gateway</title></head>",
            "<body>Service Unavailable</body>",
            """<div class="err">500</div>""",
            "<p>Server Error</p>",
            "<h1>502 Bad Gateway</h1>",
            "<title>504 Gateway Time-out</title>",
            """<?xml version="1.0" encoding="UTF-8"?><Error><Code>AccessDenied</Code></Error>""",
            """{"error":{"type":"mock_fault","code":500}}""",
            """{"code":500,"retryable":false}""",
            """{"detail":[{"type":"value_error.missing"}]}""",
            """[{"code":500}]""",
            "{}",
            "[]",
            """{"error":{"message":500}}""",
            """{"error":{"message":"   "}}""",
            "null",
            "500",
            "true",
            "{\"error\":{\"type\":\"big\"",
            "{\n  \"error\": {\"code\": 500",
            """[{"error":""",
            "[\n  {\"error\": {\"message\": \"cut",
            """{"error":{"message":"<!DOCTYPE html><html>502</html>"}}""",
        )
        for (raw in forbidden) {
            assertNull(HttpFailure.extractErrorDetail(raw), "must return null for raw=$raw")
        }
    }

    @Test
    fun `format 输出与 Rust format_http_error 1 对 1 对齐且零裸 JSON 与 HTML`() {
        assertEquals(
            "服务端错误（500）：服务暂时不可用，请稍后重试：Injected Mock HTTP 500 on /v1/models",
            HttpFailure.format(
                500,
                """{"error":{"message":"Injected Mock HTTP 500 on /v1/models","type":"mock_fault"}}""",
            ),
        )
        assertEquals(
            "触发限流（429）：请求过频或余额不足，请稍后重试：Injected Mock Rate Limit 429 on /v1/models",
            HttpFailure.format(
                429,
                """{"error":{"message":"Injected Mock Rate Limit 429 on /v1/models","type":"rate_limit_error"}}""",
            ),
        )
        val opaque = HttpFailure.format(500, """{"error":{"type":"mock_fault","code":500}}""")
        assertEquals("服务端错误（500）：服务暂时不可用，请稍后重试", opaque)
        assertFalse("{" in opaque || "mock_fault" in opaque)

        val html = HttpFailure.format(502, "<!DOCTYPE html><html><body>502 Bad Gateway</body></html>")
        assertEquals("服务端错误（502）：服务暂时不可用，请稍后重试", html)
        assertFalse("<" in html)
    }

    @Test
    fun `extractVideoErrorDetail 提取可读信息并拒绝无字段 JSON、截断 JSON 与 HTML`() {
        assertEquals(
            "InvalidParameter：bad prompt",
            extractVideoErrorDetail("""{"error":{"code":"InvalidParameter","message":"bad prompt"}}"""),
        )
        assertEquals("", extractVideoErrorDetail("""{"error":{"type":"mock_fault"}}"""))
        assertEquals("", extractVideoErrorDetail("""{"error":{"type":"big""""))
        assertEquals("", extractVideoErrorDetail("<!DOCTYPE html><html><body>502</body></html>"))
    }
}

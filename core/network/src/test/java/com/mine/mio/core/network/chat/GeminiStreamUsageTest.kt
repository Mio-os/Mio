package com.mine.mio.core.network.chat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// Gemini usageMetadata 回归：thoughtsTokenCount 必须计入输出 token，缺失任一或双缺时按 Rust 语义降级。
class GeminiStreamUsageTest {

    @Test
    fun `candidatesTokenCount 与 thoughtsTokenCount 同在时求和`() {
        val payload = """
            {"usageMetadata":{"promptTokenCount":120,"candidatesTokenCount":45,"thoughtsTokenCount":300,"cachedContentTokenCount":20}}
        """.trimIndent()
        val usage = GeminiStreamFormat.parseUsage(payload)
        assertNotNull(usage)
        assertEquals(120, usage!!.promptTokens)
        assertEquals(20, usage.cachedTokens)
        assertEquals(345, usage.completionTokens)
        assertEquals(345, usage.reported?.output)
    }

    @Test
    fun `缺少 thoughtsTokenCount 时仅使用 candidatesTokenCount`() {
        val payload = """
            {"usageMetadata":{"promptTokenCount":80,"candidatesTokenCount":50}}
        """.trimIndent()
        val usage = GeminiStreamFormat.parseUsage(payload)
        assertNotNull(usage)
        assertEquals(80, usage!!.promptTokens)
        assertEquals(50, usage.completionTokens)
        assertEquals(50, usage.reported?.output)
    }

    @Test
    fun `缺少 candidatesTokenCount 但有 thoughtsTokenCount 时保留思考输出`() {
        val payload = """
            {"usageMetadata":{"promptTokenCount":60,"thoughtsTokenCount":128}}
        """.trimIndent()
        val usage = GeminiStreamFormat.parseUsage(payload)
        assertNotNull(usage)
        assertEquals(60, usage!!.promptTokens)
        assertEquals(128, usage.completionTokens)
        assertEquals(128, usage.reported?.output)
    }

    @Test
    fun `candidatesTokenCount 与 thoughtsTokenCount 均缺失时 reported output 为 null`() {
        val payload = """
            {"usageMetadata":{"promptTokenCount":42}}
        """.trimIndent()
        val usage = GeminiStreamFormat.parseUsage(payload)
        assertNotNull(usage)
        assertEquals(42, usage!!.promptTokens)
        assertEquals(0, usage.completionTokens)
        assertNull(usage.reported?.output)
    }

    @Test
    fun `缺少 usageMetadata 时返回 null`() {
        assertNull(GeminiStreamFormat.parseUsage("""{"candidates":[]}"""))
    }
}

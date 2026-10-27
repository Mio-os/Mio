package com.mine.minechat.core.tools.local.webgrab

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * [WebGrabJsUnescape] 契约测试：WebView 回执是 JSON 字符串字面量，
 * 解包错了会表现为「换行变成 \n 两个字符」「中文变成 \uXXXX」——抓取质量的第一道坑。
 */
class WebGrabJsUnescapeTest {

    @Test
    fun `中文与换行正确还原`() {
        assertEquals("第一行\n第二行", WebGrabJsUnescape.decode("\"第一行\\n第二行\""))
    }

    @Test
    fun `unicode 转义还原为字符`() {
        assertEquals("中", WebGrabJsUnescape.decode("\"\\u4e2d\""))
        assertEquals("A中B", WebGrabJsUnescape.decode("\"A\\u4e2dB\""))
    }

    @Test
    fun `常见转义全档`() {
        assertEquals("\"", WebGrabJsUnescape.decode("\"\\\"\""))
        assertEquals("\\", WebGrabJsUnescape.decode("\"\\\\\""))
        assertEquals("/", WebGrabJsUnescape.decode("\"\\/\""))
        assertEquals("\t", WebGrabJsUnescape.decode("\"\\t\""))
        assertEquals("\r", WebGrabJsUnescape.decode("\"\\r\""))
    }

    @Test
    fun `非字符串字面量原样返回`() {
        assertEquals("null", WebGrabJsUnescape.decode("null"))
        assertEquals("123", WebGrabJsUnescape.decode("123"))
        assertEquals("", WebGrabJsUnescape.decode(""))
        assertEquals("\"", WebGrabJsUnescape.decode("\""))
    }

    @Test
    fun `未闭合的 unicode 转义不抛也不吞字符`() {
        assertEquals("abc", WebGrabJsUnescape.decode("\"abc\""))
        // 不完整转义保持字面量（含反斜杠）：宁可留下 \u12 也不静默吞字符
        assertEquals("\\u12", WebGrabJsUnescape.decode("\"\\u12\""))
    }

    @Test
    fun `大字符串逐块解包不破坏内容`() {
        val body = "行内容".repeat(20_000)
        val json = "\"" + body + "\""
        assertEquals(body, WebGrabJsUnescape.decode(json))
    }
}

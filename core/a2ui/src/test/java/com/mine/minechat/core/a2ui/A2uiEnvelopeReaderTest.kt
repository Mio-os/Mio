package com.mine.minechat.core.a2ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 信封读取器单测：半截元素丢弃 / 渐进闭合数 / 愈合规则（尾逗号·裸换行·弯引号）/ 元素级隔离 / blockBodyOf
class A2uiEnvelopeReaderTest {

    @Test
    fun `完整数组全收`() {
        val body = """[{"version":"v0.9.1","createSurface":{"surfaceId":"s1"}},{"version":"v0.9.1","updateComponents":{"surfaceId":"s1"}}]"""
        assertEquals(2, A2uiEnvelopeReader.readClosed(body).size)
    }

    @Test
    fun `半截元素丢弃已闭合照收`() {
        // 第二个元素字符串没闭合：第一个照收，第二个丢弃（数字经 canonical 发射为 1.0）
        val body = """[{"a":1},{"b":"没闭合"""
        val out = A2uiEnvelopeReader.readClosed(body)
        assertEquals(1, out.size)
        assertEquals("""{"a":1.0}""", out[0])
    }

    @Test
    fun `渐进闭合数随截断点递增`() {
        val full = """[{"a":1},{"b":2},{"c":3}]"""
        assertEquals(0, A2uiEnvelopeReader.readClosed("").size)
        assertEquals(0, A2uiEnvelopeReader.readClosed("""[{"a":1""").size)
        assertEquals(1, A2uiEnvelopeReader.readClosed("""[{"a":1},""" ).size)
        assertEquals(2, A2uiEnvelopeReader.readClosed("""[{"a":1},{"b":2},""").size)
        assertEquals(3, A2uiEnvelopeReader.readClosed(full).size)
    }

    @Test
    fun `数字被截丢弃`() {
        assertEquals(0, A2uiEnvelopeReader.readClosed("""[12""").size)
        assertEquals(1, A2uiEnvelopeReader.readClosed("""[12,""").size)
    }

    @Test
    fun `字面量前缀未完丢弃`() {
        assertEquals(0, A2uiEnvelopeReader.readClosed("""[tru""").size)
        assertEquals(1, A2uiEnvelopeReader.readClosed("""[true,""").size)
    }

    @Test
    fun `尾逗号愈合`() {
        assertEquals(1, A2uiEnvelopeReader.readClosed("""[{"a":1},]""").size)
        assertEquals(1, A2uiEnvelopeReader.readClosed("""[{"a":1,}]""").size)
    }

    @Test
    fun `字符串裸换行按内容收下且发射为合法转义`() {
        val out = A2uiEnvelopeReader.readClosed("""[{"text":"第一行
第二行"}]""")
        assertEquals(1, out.size)
        assertTrue(out[0].contains("\\n"), "裸换行应转义为 \\n 发射：${out[0]}")
    }

    @Test
    fun `弯引号拉直重读`() {
        // 键的引号是中文弯引号：严格段 Malformed → 拉直重读成功
        val out = A2uiEnvelopeReader.readClosed("[{“a”:1}]")
        assertEquals(1, out.size)
        assertTrue(out[0].contains("\"a\""), "弯引号应拉直为键：${out[0]}")
    }

    @Test
    fun `元素级隔离烂元素截停前面的照收`() {
        // 第二个元素键没引号（烂）：第一个照收，之后截停
        val out = A2uiEnvelopeReader.readClosed("""[{"a":1},{b:2}]""")
        assertEquals(1, out.size)
    }

    @Test
    fun extraQuoteAfterComponentTextLeavesOnlyTheStreamingPrefix() {
        val body = """
            [
              {"createSurface":{"surfaceId":"s"}},
              {"updateComponents":{"surfaceId":"s","components":[{"id":"root","component":"Text","text":"Hello",",
              "variant":"body"}]}},
              {"updateDataModel":{"surfaceId":"s","path":"/","value":{}}}
            ]
        """.trimIndent()

        val broken = A2uiEnvelopeReader.read(body)
        assertEquals(1, broken.envelopes.size)
        assertFalse(broken.complete)

        val corrected = A2uiEnvelopeReader.read(body.replace(",\",\n", ",\n"))
        assertEquals(3, corrected.envelopes.size)
        assertTrue(corrected.complete)
    }

    @Test
    fun arrayMustCloseAndConsumeTheWholeBody() {
        val prefix = """[{"createSurface":{"surfaceId":"s"}}"""
        assertFalse(A2uiEnvelopeReader.read(prefix).complete)
        assertFalse(A2uiEnvelopeReader.read("$prefix] trailing text").complete)
        assertTrue(A2uiEnvelopeReader.read("$prefix] \n").complete)
    }

    @Test
    fun `单对象形态兼容`() {
        val out = A2uiEnvelopeReader.readClosed("""{"version":"v0.9.1","createSurface":{"surfaceId":"s1"}}""")
        assertEquals(1, out.size)
    }

    @Test
    fun `嵌套深结构往返保真`() {
        val body = """[{"updateComponents":{"surfaceId":"s","components":[{"id":"root","component":"Card","child":"c"},{"id":"c","component":"Column","children":["t1","t2"]}]}}]"""
        val out = A2uiEnvelopeReader.readClosed(body)
        assertEquals(1, out.size)
        assertTrue(out[0].contains("\"component\":\"Card\""))
        assertTrue(out[0].contains("\"children\":[\"t1\",\"t2\"]"))
    }

    @Test
    fun `unicode 转义保真`() {
        val out = A2uiEnvelopeReader.readClosed("""[{"text":"\u4e2d\u6587"}]""")
        assertEquals(1, out.size)
        assertTrue(out[0].contains("中文"))
    }

    @Test
    fun `blockBodyOf 剥标签`() {
        assertEquals("[1]", A2uiEnvelopeReader.blockBodyOf("<a2ui-json>[1]</a2ui-json>"))
        assertEquals("[1", A2uiEnvelopeReader.blockBodyOf("<a2ui-json>[1"))
        assertEquals("[1]", A2uiEnvelopeReader.blockBodyOf("<a2ui-json>[1]</a2ui-json>尾部"))
        assertEquals("", A2uiEnvelopeReader.blockBodyOf(""))
    }
}

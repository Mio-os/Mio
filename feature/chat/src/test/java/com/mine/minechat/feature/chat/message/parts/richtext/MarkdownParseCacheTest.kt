package com.mine.minechat.feature.chat.message.parts.richtext

import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 解析产物组合外缓存单测：命中同实例、latex 开关与内容都参与键、命中不重解析、LRU 满逐出最久未用。
class MarkdownParseCacheTest {

    private fun artifact(html: String, formulas: List<String> = emptyList(), sourceLength: Int = html.length) =
        MarkdownArtifact(
            formulas,
            Jsoup.parse(html),
            sourceLength = sourceLength,
        )

    @Test
    fun `literal strong tags and bold text have distinct inline and block cache signatures`() {
        val literal = parseToArtifactCached("""\<strong>x\</strong>""", latex = false).document.select("p").single()
        val bold = parseToArtifactCached("**x**", latex = false).document.select("p").single()
        assertEquals("<strong>x</strong>", literal.text())
        assertEquals("x", bold.select("strong").single().text())

        assertNotEquals(
            inlineContentSignature(literal.childNodes(), emptyList()),
            inlineContentSignature(bold.childNodes(), emptyList()),
        )
        assertNotEquals(blockContentSignature(literal, emptyList()), blockContentSignature(bold, emptyList()))
    }

    @Test
    fun `only long source uses the paging budget`() {
        val dense = "<p>x</p>".repeat(50)
        assertTrue(artifact(dense, sourceLength = BodyPagingEnableChars).blockPrefixChars.isEmpty())
        val long = artifact(dense, sourceLength = BodyPagingEnableChars + 1)
        assertEquals(long.blocks.size + 1, long.blockPrefixChars.size)
        assertTrue(bodyVisibleEnd(long.blockPrefixChars, 1) < long.blocks.size)
    }

    @Test
    fun `cold parse returns the complete artifact for single character and multiline body`() {
        val single = parseToArtifactCached("字", latex = true)
        val multiline = parseToArtifactCached("**第一段**\n\n第二段", latex = true)
        assertEquals("字", single.document.body().text())
        assertEquals("第一段", multiline.document.selectFirst("strong")?.text())
        assertEquals("第一段 第二段", multiline.document.body().text())
    }

    @Test
    fun `artifact keeps code source order and table model`() {
        val a = artifact("<pre><code class=language-kotlin>x</code></pre><table><tr><td>y</td></tr></table><pre>z</pre>")
        assertEquals(listOf("x", "z"), a.preElements.map { a.codeBlocks.getValue(it).code })
        assertEquals(listOf(0, 1), a.preElements.map { a.preOrdinals.getValue(it) })
        assertEquals(1, a.tables.values.single()?.columnCount)
    }

    @BeforeEach
    fun setUp() {
        MarkdownParseCache.clearForTest()
    }

    @Test
    fun `写入后同键读取命中同一实例`() {
        val a = artifact("<p>hi</p>", listOf("x^2"))
        MarkdownParseCache.put("content", latex = true, artifact = a)
        assertSame(a, MarkdownParseCache.get("content", latex = true))
    }

    @Test
    fun `latex 开关参与键_同内容两态不共槽`() {
        MarkdownParseCache.put("content", latex = true, artifact = artifact("<p>x</p>"))
        assertNull(MarkdownParseCache.get("content", latex = false))
    }

    @Test
    fun `内容不同不命中`() {
        MarkdownParseCache.put("content-a", latex = true, artifact = artifact("<p>a</p>"))
        assertNull(MarkdownParseCache.get("content-b", latex = true))
    }

    @Test
    fun `parseToArtifactCached 命中缓存直返_不再解析`() {
        val a = artifact("<p>cached</p>")
        MarkdownParseCache.put("content", latex = true, artifact = a)
        // 命中 = 同一实例直接返回（若走解析路径会新建实例且触到 android.util.Log）
        assertSame(a, parseToArtifactCached("content", latex = true))
    }

    @Test
    fun `stable blocks stay equal across streaming parses and trailing formula appends`() {
        val first = artifact("<h1>标题</h1><p>公式 \uE000I0\uE001</p><p>尾部一</p>", listOf("x^2"))
        val second = artifact("<h1>标题</h1><p>公式 \uE000I0\uE001</p><p>尾部一二 \uE000I1\uE001</p>", listOf("x^2", "y^2"))
        assertEquals(first.stableBlocks[0], second.stableBlocks[0])
        assertEquals(first.stableBlocks[1], second.stableBlocks[1])
        assertNotEquals(first.stableBlocks[2], second.stableBlocks[2])
        assertEquals(
            inlineContentSignature(first.blocks[1].childNodes(), first.formulas),
            inlineContentSignature(second.blocks[1].childNodes(), second.formulas),
        )
    }

    @Test
    fun `streaming intermediate parses do not pollute shared cache`() {
        val historical = artifact("<p>history</p>")
        MarkdownParseCache.put("history", latex = true, artifact = historical)

        val streamDraft = parseToArtifactCached("streaming draft 1", latex = true, cacheResult = false)
        assertEquals("streaming draft 1", streamDraft.document.body().text())
        assertNull(MarkdownParseCache.get("streaming draft 1", latex = true))
        assertSame(historical, MarkdownParseCache.get("history", latex = true))
    }

    @Test
    fun `LRU 满逐出最久未用_近期访问的存活`() {
        val cap = MarkdownParseCache.MAX_ENTRIES
        fun content(i: Int) = "content-$i"
        fun put(i: Int) = MarkdownParseCache.put(content(i), latex = true, artifact = artifact("<p>$i</p>"))

        repeat(cap) { put(it) }
        // 访问 0 号刷新其新鲜度 → 再写入一条，最久未用的 1 号被逐出
        MarkdownParseCache.get(content(0), latex = true)
        put(cap)

        assertNull(MarkdownParseCache.get(content(1), latex = true))
        assertTrue(MarkdownParseCache.get(content(0), latex = true) != null)
        assertTrue(MarkdownParseCache.get(content(cap), latex = true) != null)
    }
}

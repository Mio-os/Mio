package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.core.contentui.render.BodyPagingEnableChars
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.MarkdownParseCache
import com.mine.mio.core.contentui.render.blockContentSignature
import com.mine.mio.core.contentui.render.bodyVisibleEnd
import com.mine.mio.core.contentui.render.inlineContentSignature
import com.mine.mio.core.contentui.render.parseToArtifactCached
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.TableCellModel
import com.mine.mio.core.contentui.document.TableRowModel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 解析产物组合外缓存单测：命中同实例、latex 开关与内容都参与键、命中不重解析、LRU 满逐出最久未用。
class MarkdownParseCacheTest {

    private fun para(text: String, id: String = "p0") =
        DocumentBlock.Paragraph(id, listOf(InlineNode.Text(text)))

    private fun artifact(blocks: List<DocumentBlock>, formulas: List<String> = emptyList(), sourceLength: Int = 16) =
        MarkdownArtifact(formulas, blocks, sourceLength = sourceLength)

    @Test
    fun `literal strong tags and bold text have distinct inline and block cache signatures`() {
        val literal = parseToArtifactCached("""\<strong>x\</strong>""", latex = false)
            .blocks.single() as DocumentBlock.Paragraph
        val bold = parseToArtifactCached("**x**", latex = false)
            .blocks.single() as DocumentBlock.Paragraph
        assertEquals("<strong>x</strong>", blocksSelectionText(listOf(literal)))
        assertEquals(listOf(InlineNode.Strong(listOf(InlineNode.Text("x")))), bold.inlines.map { stripSpans(it) })

        assertNotEquals(inlineContentSignature(literal.inlines), inlineContentSignature(bold.inlines))
        assertNotEquals(blockContentSignature(literal), blockContentSignature(bold))
    }

    private fun stripSpans(node: InlineNode): InlineNode = when (node) {
        is InlineNode.Text -> InlineNode.Text(node.value)
        is InlineNode.Strong -> InlineNode.Strong(node.children.map(::stripSpans))
        else -> node
    }

    @Test
    fun `only long source uses the paging budget`() {
        val dense = List(50) { para("x", "p$it") }
        assertTrue(artifact(dense, sourceLength = BodyPagingEnableChars).blockPrefixChars.isEmpty())
        val long = artifact(dense, sourceLength = BodyPagingEnableChars + 1)
        assertEquals(long.blocks.size + 1, long.blockPrefixChars.size)
        assertTrue(bodyVisibleEnd(long.blockPrefixChars, 1) < long.blocks.size)
    }

    @Test
    fun `cold parse returns the complete artifact for single character and multiline body`() {
        val single = parseToArtifactCached("字", latex = true)
        val multiline = parseToArtifactCached("**第一段**\n\n第二段", latex = true)
        assertEquals("字", blocksSelectionText(single.blocks))
        val firstPara = multiline.blocks[0] as DocumentBlock.Paragraph
        assertTrue(firstPara.inlines.single() is InlineNode.Strong)
        assertEquals("第一段\n第二段", blocksSelectionText(multiline.blocks))
    }

    @Test
    fun `artifact keeps code source order and table model`() {
        val a = artifact(
            listOf(
                DocumentBlock.CodeFence("c0", "kotlin", "x", rawCode = "x", codeOrdinal = 0),
                DocumentBlock.Table("t0", emptyList(), listOf(TableRowModel(listOf(TableCellModel(listOf(InlineNode.Text("y"))))))),
                DocumentBlock.CodeFence("c1", "", "z", rawCode = "z", codeOrdinal = 1),
            ),
        )
        assertEquals(listOf("x", "z"), a.codeSources.map { it.code })
        assertEquals(listOf(0, 1), a.stableBlocks.mapNotNull { it.preOrdinal })
        assertEquals(1, a.stableBlocks[1].tableModel?.columnCount)
    }

    @BeforeEach
    fun setUp() {
        MarkdownParseCache.clearForTest()
    }

    @Test
    fun `写入后同键读取命中同一实例`() {
        val a = artifact(listOf(para("hi")), listOf("x^2"))
        MarkdownParseCache.put("content", latex = true, artifact = a)
        assertSame(a, MarkdownParseCache.get("content", latex = true))
    }

    @Test
    fun `latex 开关参与键_同内容两态不共槽`() {
        MarkdownParseCache.put("content", latex = true, artifact = artifact(listOf(para("x"))))
        assertNull(MarkdownParseCache.get("content", latex = false))
    }

    @Test
    fun `内容不同不命中`() {
        MarkdownParseCache.put("content-a", latex = true, artifact = artifact(listOf(para("a"))))
        assertNull(MarkdownParseCache.get("content-b", latex = true))
    }

    @Test
    fun `parseToArtifactCached 命中缓存直返_不再解析`() {
        val a = artifact(listOf(para("cached")))
        MarkdownParseCache.put("content", latex = true, artifact = a)
        assertSame(a, parseToArtifactCached("content", latex = true))
    }

    @Test
    fun `stable blocks stay equal across streaming parses and trailing formula appends`() {
        val first = artifact(
            listOf(
                DocumentBlock.Heading("h0", 1, listOf(InlineNode.Text("标题"))),
                DocumentBlock.Paragraph("p1", listOf(InlineNode.Text("公式 "), InlineNode.InlineMath("x^2", 0))),
                para("尾部一", "p2"),
            ),
            listOf("x^2"),
        )
        val second = artifact(
            listOf(
                DocumentBlock.Heading("h0", 1, listOf(InlineNode.Text("标题"))),
                DocumentBlock.Paragraph("p1", listOf(InlineNode.Text("公式 "), InlineNode.InlineMath("x^2", 0))),
                DocumentBlock.Paragraph("p2", listOf(InlineNode.Text("尾部一二 "), InlineNode.InlineMath("y^2", 1))),
            ),
            listOf("x^2", "y^2"),
        )
        assertEquals(first.stableBlocks[0], second.stableBlocks[0])
        assertEquals(first.stableBlocks[1], second.stableBlocks[1])
        assertNotEquals(first.stableBlocks[2], second.stableBlocks[2])
        assertEquals(
            inlineContentSignature((first.blocks[1] as DocumentBlock.Paragraph).inlines),
            inlineContentSignature((second.blocks[1] as DocumentBlock.Paragraph).inlines),
        )
    }

    @Test
    fun `streaming intermediate parses do not pollute shared cache`() {
        val historical = artifact(listOf(para("history")))
        MarkdownParseCache.put("history", latex = true, artifact = historical)

        val streamDraft = parseToArtifactCached("streaming draft 1", latex = true, cacheResult = false)
        assertEquals("streaming draft 1", blocksSelectionText(streamDraft.blocks))
        assertNull(MarkdownParseCache.get("streaming draft 1", latex = true))
        assertSame(historical, MarkdownParseCache.get("history", latex = true))
    }

    @Test
    fun `LRU 满逐出最久未用_近期访问的存活`() {
        val cap = MarkdownParseCache.MAX_ENTRIES
        fun content(i: Int) = "content-$i"
        fun put(i: Int) = MarkdownParseCache.put(content(i), latex = true, artifact = artifact(listOf(para("$i"))))

        repeat(cap) { put(it) }
        MarkdownParseCache.get(content(0), latex = true)
        put(cap)

        assertNull(MarkdownParseCache.get(content(1), latex = true))
        assertTrue(MarkdownParseCache.get(content(0), latex = true) != null)
        assertTrue(MarkdownParseCache.get(content(cap), latex = true) != null)
    }
}

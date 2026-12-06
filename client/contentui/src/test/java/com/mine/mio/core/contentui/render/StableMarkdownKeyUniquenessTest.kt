package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.cache.FinalMarkdownCodec
import com.mine.mio.core.contentui.cache.FinalMarkdownMaxEntry

import com.mine.mio.core.contentui.document.ChatDocumentCompiler
import com.mine.mio.core.contentui.document.CompletionMode
import com.mine.mio.core.contentui.document.DisplayOptions
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.DocumentId
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.SourceSpan
import com.mine.mio.core.contentui.document.SourceStamp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

class StableMarkdownKeyUniquenessTest {

    @Test
    fun `编译器入口同级去重保证不产出重复 blockId 防重键崩溃`() {
        val blocks = listOf(
            DocumentBlock.Paragraph("dup", listOf(InlineNode.Text("first"))),
            DocumentBlock.Paragraph("unique", listOf(InlineNode.Text("second"))),
            DocumentBlock.Paragraph("dup", listOf(InlineNode.Text("third"))),
            DocumentBlock.Paragraph("dup", listOf(InlineNode.Text("fourth"))),
        )
        val normalized = com.mine.mio.core.contentui.document.ensureUniqueSiblingBlockIds(blocks)
        val artifact = MarkdownArtifact(emptyList(), normalized)
        val keys = artifact.stableBlocks.map { it.stableKey }

        assertEquals(listOf("dup", "unique", "dup#2", "dup#3"), keys)
        assertEquals(blocks.size, keys.toSet().size)
    }

    @Test
    fun `流式冻结前缀增量编译与冷编译产出完全一致的顶层 blockId 不触发表格等块重建`() {
        val options = DisplayOptions(markdownEnabled = true, latexEnabled = true, htmlEnabled = true)
        val compiler = ChatDocumentCompiler()
        val id = DocumentId("stream/key-stability")
        val step1 = "先导段落说明。\n\n<div><p>前置 HTML 块</p></div>\n\n"
        val step2 = step1 + "| 工具 | 说明 |\n| --- | --- |\n| search | 检索 |\n"
        val step3 = step2 + "| fetch | 抓取 |\n\n收尾总结段。"

        compiler.compile(id, SourceStamp(1L, 1L, CompletionMode.STREAMING_REPAIR), options, step1)
        compiler.compile(id, SourceStamp(1L, 2L, CompletionMode.STREAMING_REPAIR), options, step2)
        val streamed = compiler.compile(id, SourceStamp(1L, 3L, CompletionMode.TERMINAL), options, step3)
        val cold = ChatDocumentCompiler.compileCold(
            id = DocumentId("cold/key-stability"),
            stamp = SourceStamp(1L, 1L, CompletionMode.TERMINAL),
            options = options,
            s1Source = step3,
        )

        assertEquals(
            cold.blocks.map { it.blockId },
            streamed.blocks.map { it.blockId },
        )
    }

    @Test
    fun `HTML 容器流式尾段增量编译递归重锚深层子块 blockId 不遗留 html-active 临时前缀`() {
        val options = DisplayOptions(markdownEnabled = true, latexEnabled = true, htmlEnabled = true)
        val compiler = ChatDocumentCompiler()
        val id = DocumentId("stream/html-nested-key")
        val step1 = "<div><p>第一段</p>"
        val step2 = step1 + "<div><p>嵌套子段</p><ul><li>条目一</li></ul></div>"
        val step3 = step2 + "</div>"

        compiler.compile(id, SourceStamp(1L, 1L, CompletionMode.STREAMING_REPAIR), options, step1)
        val mid = compiler.compile(id, SourceStamp(1L, 2L, CompletionMode.STREAMING_REPAIR), options, step2)
        val fin = compiler.compile(id, SourceStamp(1L, 3L, CompletionMode.TERMINAL), options, step3)

        fun collectIds(blocks: List<DocumentBlock>): List<String> = buildList {
            for (b in blocks) {
                add(b.blockId)
                when (b) {
                    is DocumentBlock.Blockquote -> addAll(collectIds(b.children))
                    is DocumentBlock.Details -> addAll(collectIds(b.children))
                    is DocumentBlock.StyledContainer -> addAll(collectIds(b.children))
                    is DocumentBlock.ListBlock -> b.items.forEach { item ->
                        add(item.blockId)
                        addAll(collectIds(item.blocks))
                    }
                    else -> Unit
                }
            }
        }

        val midIds = collectIds(mid.blocks)
        assertFalse(midIds.any { it.startsWith("html-active") }, "Found transient prefix in $midIds")
        assertEquals(collectIds(fin.blocks), midIds)
    }

    @Test
    fun `TableModel 语义判等忽略 s2Span 差异保证流式与磁盘解码表格命中同一缓存键`() {
        val md = "前文段落。\n\n| 列A | 列B |\n| --- | ---: |\n| **粗体** | `code` |"
        val compiled = parseToArtifactCached(md, latex = true, cacheResult = false)
        val encoded = FinalMarkdownCodec.encode(compiled, FinalMarkdownMaxEntry)
        assertNotNull(encoded)
        val decoded = FinalMarkdownCodec.decode(encoded!!)
        assertNotNull(decoded)

        val compiledTable = compiled.blocks.filterIsInstance<DocumentBlock.Table>().single()
        val decodedTable = decoded!!.blocks.filterIsInstance<DocumentBlock.Table>().single()
        val compiledTextSpan = (compiledTable.rows[0].cells[0].inlines[0] as InlineNode.Text).s2Span
        val decodedTextSpan = (decodedTable.rows[0].cells[0].inlines[0] as InlineNode.Text).s2Span
        assertFalse(compiledTextSpan == SourceSpan.EMPTY)
        assertEquals(SourceSpan.EMPTY, decodedTextSpan)

        val modelA = buildTableModel(compiledTable)!!
        val modelB = buildTableModel(decodedTable)!!
        assertEquals(modelA, modelB)
        assertEquals(modelA.hashCode(), modelB.hashCode())
    }
}

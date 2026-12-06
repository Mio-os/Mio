package com.mine.mio.core.contentui

import com.mine.mio.core.contentui.document.ChatDocumentCompiler
import com.mine.mio.core.contentui.document.CompletionMode
import com.mine.mio.core.contentui.document.DisplayOptions
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.DocumentId
import com.mine.mio.core.contentui.document.SourceStamp
import com.mine.mio.core.contentui.cache.FinalMarkdownCodec
import com.mine.mio.core.contentui.cache.FinalMarkdownMaxEntry
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.blockContentSignature
import com.mine.mio.core.contentui.render.buildTableModel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 全块型 Key 稳定性与语义缓存契约测试：
 * 锁死「流式增量 ≡ HTML 活尾 ≡ 全量冷编译 ≡ 磁盘解码」全树 blockId 100% 一致、同级零重键、语义缓存键跨代等价。
 */
class DocumentKeyStabilityContractTest {

    private val fullOptions = DisplayOptions(markdownEnabled = true, latexEnabled = true, htmlEnabled = true)

    private val allBlockKindsSegments = listOf(
        "# 一级标题\n\n前导段落含 **粗体**、`code` 与行内公式 \$E=mc^2\$。\n\n",
        "> 引用首段\n>\n> 引用二段\n\n",
        "1. 有序一\n   - 嵌套无序 A\n   - 嵌套无序 B\n2. 有序二\n\n",
        "```kotlin\nval x = 1\nprintln(x)\n```\n\n",
        "| 列一 | 列二 | 列三 |\n| --- | :---: | ---: |\n| A | **B** | `c` |\n| 1 | \$x+1\$ | 3 |\n\n",
        "---\n\n\$\$\n\\sum_{i=1}^{n} i = \\frac{n(n+1)}{2}\n\$\$\n\n",
        "![示例图](https://example.com/a.png)\n\n",
        "<svg width=\"120\" height=\"40\"><rect width=\"120\" height=\"40\"/></svg>\n\n",
        "<details open><summary>折叠标题</summary><p>折叠正文</p><table><tr><th>H</th></tr><tr><td>V</td></tr></table></details>\n\n",
        "<div><p>容器首段</p><div><p>深层段落</p><ul><li>深层列表项</li></ul></div></div>\n\n收尾段落。",
    )

    @Test
    fun `全 12 类 DocumentBlock 逐段流式增量编译与冷编译全树 blockId 完全一致且同级零重键`() {
        val compiler = ChatDocumentCompiler()
        val id = DocumentId("contract/all-blocks")
        val fullSource = allBlockKindsSegments.joinToString("")

        val acc = StringBuilder()
        var rev = 0L
        allBlockKindsSegments.forEachIndexed { idx, seg ->
            acc.append(seg)
            val mode = if (idx == allBlockKindsSegments.lastIndex) CompletionMode.TERMINAL else CompletionMode.STREAMING_REPAIR
            compiler.compile(id, SourceStamp(1L, ++rev, mode), fullOptions, acc.toString())
        }
        val streamed = compiler.compile(id, SourceStamp(1L, ++rev, CompletionMode.TERMINAL), fullOptions, fullSource)
        val cold = ChatDocumentCompiler.compileCold(
            id = DocumentId("contract/cold"),
            stamp = SourceStamp(1L, 1L, CompletionMode.TERMINAL),
            options = fullOptions,
            s1Source = fullSource,
        )

        val coveredKinds = collectBlockKinds(cold.blocks)
        assertTrue(coveredKinds.size >= 11, "Contract fixture should cover all block kinds, got=$coveredKinds")
        assertEquals(collectBlockIdTree(cold.blocks), collectBlockIdTree(streamed.blocks))
        assertSiblingIdsUnique(streamed.blocks)
        assertSiblingIdsUnique(cold.blocks)
    }

    @Test
    fun `HTML 容器活尾增量编译与终态规范编译全树 blockId 一致且零临时前缀残留`() {
        val compiler = ChatDocumentCompiler()
        val id = DocumentId("contract/html-tail")
        val steps = listOf(
            "<div><p>第一段</p>",
            "<div><p>第一段</p><details><summary>展开</summary><p>内部段</p></details>",
            "<div><p>第一段</p><details><summary>展开</summary><p>内部段</p></details><div><ul><li>一</li><li>二</li></ul></div>",
            "<div><p>第一段</p><details><summary>展开</summary><p>内部段</p></details><div><ul><li>一</li><li>二</li></ul></div></div>",
        )
        val snapshots = steps.mapIndexed { i, src ->
            val mode = if (i == steps.lastIndex) CompletionMode.TERMINAL else CompletionMode.STREAMING_REPAIR
            compiler.compile(id, SourceStamp(1L, i + 1L, mode), fullOptions, src)
        }
        val midTree = collectBlockIdTree(snapshots[2].blocks)
        val finalTree = collectBlockIdTree(snapshots[3].blocks)
        assertFalse(midTree.any { it.contains("html-active") }, "Transient prefix leaked: $midTree")
        assertEquals(finalTree, midTree)
        assertSiblingIdsUnique(snapshots[3].blocks)
    }

    @Test
    fun `磁盘编解码往返后全树 blockId、块语义签名与表格缓存模型完全一致`() {
        val fullSource = allBlockKindsSegments.joinToString("")
        val cold = ChatDocumentCompiler.compileCold(
            id = DocumentId("contract/codec"),
            stamp = SourceStamp(1L, 1L, CompletionMode.TERMINAL),
            options = fullOptions,
            s1Source = fullSource,
        )
        val artifact = MarkdownArtifact(cold.formulas, cold.blocks, fullSource.length)
        val encoded = FinalMarkdownCodec.encode(artifact, FinalMarkdownMaxEntry)
        assertNotNull(encoded)
        val decoded = FinalMarkdownCodec.decode(encoded!!)
        assertNotNull(decoded)

        assertEquals(collectBlockIdTree(artifact.blocks), collectBlockIdTree(decoded!!.blocks))
        assertEquals(
            artifact.blocks.map(::blockContentSignature),
            decoded.blocks.map(::blockContentSignature),
        )

        val memTables = collectTables(artifact.blocks)
        val diskTables = collectTables(decoded.blocks)
        assertEquals(memTables.size, diskTables.size)
        assertTrue(memTables.isNotEmpty())
        memTables.zip(diskTables).forEach { (a, b) ->
            val modelA = buildTableModel(a)!!
            val modelB = buildTableModel(b)!!
            assertEquals(modelA, modelB)
            assertEquals(modelA.hashCode(), modelB.hashCode())
        }
    }

    private fun collectBlockIdTree(blocks: List<DocumentBlock>): List<String> = buildList {
        for (b in blocks) {
            add("${b::class.simpleName}:${b.blockId}")
            when (b) {
                is DocumentBlock.Blockquote -> addAll(collectBlockIdTree(b.children))
                is DocumentBlock.Details -> addAll(collectBlockIdTree(b.children))
                is DocumentBlock.StyledContainer -> addAll(collectBlockIdTree(b.children))
                is DocumentBlock.ListBlock -> b.items.forEach { item ->
                    add("ListItem:${item.blockId}")
                    addAll(collectBlockIdTree(item.blocks))
                }
                else -> Unit
            }
        }
    }

    private fun collectBlockKinds(blocks: List<DocumentBlock>): Set<String> = buildSet {
        for (b in blocks) {
            add(b::class.simpleName ?: "")
            when (b) {
                is DocumentBlock.Blockquote -> addAll(collectBlockKinds(b.children))
                is DocumentBlock.Details -> addAll(collectBlockKinds(b.children))
                is DocumentBlock.StyledContainer -> addAll(collectBlockKinds(b.children))
                is DocumentBlock.ListBlock -> b.items.forEach { addAll(collectBlockKinds(it.blocks)) }
                else -> Unit
            }
        }
    }

    private fun collectTables(blocks: List<DocumentBlock>): List<DocumentBlock.Table> = buildList {
        for (b in blocks) {
            when (b) {
                is DocumentBlock.Table -> add(b)
                is DocumentBlock.Blockquote -> addAll(collectTables(b.children))
                is DocumentBlock.Details -> addAll(collectTables(b.children))
                is DocumentBlock.StyledContainer -> addAll(collectTables(b.children))
                is DocumentBlock.ListBlock -> b.items.forEach { addAll(collectTables(it.blocks)) }
                else -> Unit
            }
        }
    }

    private fun assertSiblingIdsUnique(blocks: List<DocumentBlock>) {
        val ids = blocks.map { it.blockId }
        assertEquals(ids.size, ids.toSet().size, "Duplicate sibling blockIds: $ids")
        for (b in blocks) {
            when (b) {
                is DocumentBlock.Blockquote -> assertSiblingIdsUnique(b.children)
                is DocumentBlock.Details -> assertSiblingIdsUnique(b.children)
                is DocumentBlock.StyledContainer -> assertSiblingIdsUnique(b.children)
                is DocumentBlock.ListBlock -> {
                    val itemIds = b.items.map { it.blockId }
                    assertEquals(itemIds.size, itemIds.toSet().size, "Duplicate ListItem blockIds: $itemIds")
                    b.items.forEach { assertSiblingIdsUnique(it.blocks) }
                }
                else -> Unit
            }
        }
    }
}

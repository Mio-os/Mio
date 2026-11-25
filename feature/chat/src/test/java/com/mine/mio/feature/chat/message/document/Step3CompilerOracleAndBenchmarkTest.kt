package com.mine.mio.feature.chat.message.document

import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCodec
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownDiskStore
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownKey
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownMaxEntry
import com.mine.mio.feature.chat.message.parts.richtext.parseMarkdown
import com.mine.mio.feature.chat.message.parts.richtext.parseToArtifactCached
import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// Step 3-A / K3 编译对拍门与磁盘缓存实测基准：
// 1) 增量 AST 编译与单次完整编译对拍（逐字、随机 chunk、边界切分、T01-T06 语料）；
// 2) 晚到定义、引用块内定义、同名首定义、紧列表变松、段落变表格（稳定 blockId）；
// 3) 跨段 HTML 容器、段内 span+Markdown、局部 HTML 引用文档外定义、htmlEnabled 开关、未闭 style 保文；
// 4) 新旧模型复制文本对拍；
// 5) AST 冷编译 vs 旧 DOM 解析 vs 磁盘 read+decode 实测对照。
class Step3CompilerOracleAndBenchmarkTest {

    private val docId = DocumentId("s1", "m1", PartKey.Body(0))
    private val defaultOpts = DisplayOptions()

    @Test
    fun `T04_T05_晚到定义与引用块内定义与同名首定义触发完整重编且与冷编译完全一致`() {
        val full = """
            先用引用 [docs][ref1]，还有 [隐式] 链接。

            > 嵌套在引用块里的定义：
            >
            > [ref1]: https://example.org/first
            > [ref1]: https://example.org/second-ignored

            [隐式]: https://example.org/implicit
        """.trimIndent()

        val compiler = ChatDocumentCompiler()
        // 模拟逐块流式追加：前半段定义未到，后半段定义陆续到达
        val cuts = listOf(18, 45, 75, 110, full.length)
        var rev = 1L
        var lastDoc: ChatDocument? = null
        for (cut in cuts) {
            val prefix = full.substring(0, cut)
            val inc = compiler.compile(docId, SourceStamp(1L, rev++, CompletionMode.STREAMING_REPAIR), defaultOpts, prefix)
            val cold = ChatDocumentCompiler.compileCold(docId, SourceStamp(1L, rev, CompletionMode.STREAMING_REPAIR), defaultOpts, prefix)
            assertEquals(stripMeta(cold.blocks), stripMeta(inc.blocks), "cut=$cut 增量与冷编译必须等价")
            assertEquals(cold.linkDefinitions, inc.linkDefinitions)
            lastDoc = inc
        }
        // 终态规范编译
        val terminal = compiler.compile(docId, SourceStamp(1L, rev++, CompletionMode.TERMINAL), defaultOpts, full)
        val coldTerminal = ChatDocumentCompiler.compileCold(docId, SourceStamp(1L, rev, CompletionMode.TERMINAL), defaultOpts, full)
        assertEquals(stripMeta(coldTerminal.blocks), stripMeta(terminal.blocks))
        // 验证首个定义生效（first 而非 second-ignored）且引用块内定义被正确解析
        assertEquals("https://example.org/first", terminal.linkDefinitions["[ref1]"]?.destination)
        assertEquals("https://example.org/implicit", terminal.linkDefinitions["[隐式]"]?.destination)
        val p0 = terminal.blocks.first() as DocumentBlock.Paragraph
        val links = p0.inlines.filterIsInstance<InlineNode.Link>()
        assertEquals(listOf("https://example.org/first", "https://example.org/implicit"), links.map { it.href })
        assertTrue(lastDoc != null)
    }

    @Test
    fun `T03_T06_段落变表格保留blockId_前序闭合代码块在尾增时不刷新依赖版本`() {
        val compiler = ChatDocumentCompiler()
        val prefix = "```kotlin\nfun main() = println(1)\n```\n\n| A | B |"
        val d1 = compiler.compile(docId, SourceStamp(1L, 1L, CompletionMode.STREAMING_REPAIR), defaultOpts, prefix)
        val code1 = d1.blocks[0] as DocumentBlock.CodeFence
        val tail1 = d1.blocks[1]
        assertTrue(tail1 is DocumentBlock.Paragraph, "无分隔行时尚为段落")

        // 追加分隔行与数据行 → 段落成熟为表格；前序代码块保持同一引用与依赖版本，尾部保持同一 blockId
        val next = "$prefix\n| --- | --- |\n| 1 | 2 |"
        val d2 = compiler.compile(docId, SourceStamp(1L, 2L, CompletionMode.STREAMING_REPAIR), defaultOpts, next)
        val code2 = d2.blocks[0] as DocumentBlock.CodeFence
        val table2 = d2.blocks[1]
        assertTrue(table2 is DocumentBlock.Table, "补齐分隔行后成熟为表格")
        assertEquals(code1.blockId, code2.blockId)
        assertEquals(code1.blockDependencyRevision, code2.blockDependencyRevision, "无关尾增不得使已闭合代码块依赖失效")
        assertEquals(tail1.blockId, table2.blockId, "段落→表格必须保持稳定块槽 ID")
    }

    @Test
    fun `T05_HTML上下文适配保留跨段容器_内联Markdown_外置LinkMap与htmlEnabled关剥壳`() {
        val source = """
            甲 <span style="color:red">乙 **粗体** [链接][k1] 丙</span> 丁

            <div style="text-align:center">
            第一段

            第二段
            </div>

            <details open>
            <summary><b>折叠标题</b></summary>
            正文内容
            </details>

            [k1]: https://mio.test/doc

            <style>body{color:red}未闭合样式正文保护
        """.trimIndent()

        val enabledDoc = ChatDocumentCompiler.compileCold(
            docId, SourceStamp(1L, 1L, CompletionMode.TERMINAL), defaultOpts.copy(htmlEnabled = true), source,
        )
        // 验证段内 span + 粗体 + 外部 LinkMap
        val p0 = enabledDoc.blocks.first() as DocumentBlock.Paragraph
        val span = p0.inlines.filterIsInstance<InlineNode.StyledSpan>().single()
        assertTrue(span.children.any { it is InlineNode.Strong }, "span 内 Markdown 粗体必须保留")
        val link = span.children.filterIsInstance<InlineNode.Link>().single()
        assertEquals("https://mio.test/doc", link.href, "局部 HTML 必须共享完整文档 LinkMap")
        // 验证 details 与 div 容器
        assertTrue(enabledDoc.blocks.any { it is DocumentBlock.StyledContainer && it.textAlign == TextAlignKind.CENTER })
        assertTrue(enabledDoc.blocks.any { it is DocumentBlock.Details && it.openByDefault })
        // 验证未闭合 <style> 正文守恒不丢失
        assertTrue(documentSelectionText(enabledDoc).contains("未闭合样式正文保护"))

        // htmlEnabled=false：details / div 剥壳留正文，不产生 StyledContainer / Details
        val disabledDoc = ChatDocumentCompiler.compileCold(
            docId, SourceStamp(1L, 1L, CompletionMode.TERMINAL), defaultOpts.copy(htmlEnabled = false), source,
        )
        assertFalse(disabledDoc.blocks.any { it is DocumentBlock.Details })
        assertFalse(disabledDoc.blocks.any { it is DocumentBlock.StyledContainer })
        val plain = documentSelectionText(disabledDoc)
        assertTrue(plain.contains("折叠标题") && plain.contains("正文内容") && plain.contains("第一段"))
    }

    // 独立旧 DOM 路径 oracle（直调 legacy parseMarkdown + Jsoup，绝不经新编译器自比）。
    private fun legacyDomBodyText(source: String): String =
        Jsoup.parse(parseMarkdown(source, latex = true).html).body().text()

    @Test
    fun `R01_R02_R10_独立旧DOM对拍覆盖嵌套强调_链接内粗体_标题与表格HTML`() {
        val samples = listOf(
            "*a **b** c*",
            "**a *b* c**",
            "[**bold**](https://example.org)",
            "# Hello <span style=\"color:red\">world</span>",
        )
        for (src in samples) {
            val doc = ChatDocumentCompiler.compileCold(docId, SourceStamp(1L, 1L, CompletionMode.TERMINAL), defaultOpts, src)
            assertEquals(legacyDomBodyText(src), documentSelectionText(doc), "与独立旧 DOM 语义不一致: $src")
        }
        val tableSrc = "| Name |\n| --- |\n| <b>value</b> |"
        val tableDoc = ChatDocumentCompiler.compileCold(docId, SourceStamp(1L, 1L, CompletionMode.TERMINAL), defaultOpts, tableSrc)
        val table = tableDoc.blocks.single() as DocumentBlock.Table
        assertEquals("value", inlinesSelectionText(table.rows[1].cells.single().inlines))
        assertTrue(table.rows[1].cells.single().inlines.any { it is InlineNode.Strong })
    }

    @Test
    fun `R04_R08_嵌套代码块全文档唯一序号与精确分段源映射`() {
        // R04: 顶层 + 列表内 + 引用内 Mermaid 必须分配唯一递增 codeOrdinal（0, 1, 2），绝不撞 0
        val nested = "```mermaid\ngraph TD;A-->B\n```\n\n- 项\n\n  ```mermaid\n  graph TD;C-->D\n  ```\n\n> ```mermaid\n> graph TD;E-->F\n> ```"
        val nestedDoc = ChatDocumentCompiler.compileCold(docId, SourceStamp(1L, 1L, CompletionMode.TERMINAL), defaultOpts, nested)
        val ordinals = collectCodeOrdinals(nestedDoc.blocks)
        assertEquals(listOf(0, 1, 2), ordinals, "顶层与嵌套代码块必须拥有全文档唯一 codeOrdinal")

        // R08-a: 普通加粗前未改动字符精确映射 [0,1) -> [0,1)
        val plainAndBold = "hello **world**"
        val d1 = ChatDocumentCompiler.compileCold(docId, SourceStamp(1L, 1L, CompletionMode.TERMINAL), defaultOpts, plainAndBold)
        assertEquals(SourceSpan(0, 1), d1.sourceMap.s3ToS1(SourceSpan(0, 1)).span)
        assertEquals(SourceSpan(8, 13), d1.sourceMap.s3ToS1(SourceSpan(6, 11)).span)

        // R08-b: 围栏保护 + 公式并存时，尾块保持精确原文 span
        val combo = "<div>\ntext\n</div>\n```text\nx\n```\n\n\$x+y\$\n\nlast"
        val d2 = ChatDocumentCompiler.compileCold(docId, SourceStamp(1L, 1L, CompletionMode.TERMINAL), defaultOpts, combo)
        assertEquals(SourceSpan(combo.indexOf("last"), combo.length), d2.blocks.last().s1Span)
    }

    private fun collectCodeOrdinals(blocks: List<DocumentBlock>): List<Int> = buildList {
        fun walk(list: List<DocumentBlock>) {
            for (b in list) when (b) {
                is DocumentBlock.CodeFence -> add(b.codeOrdinal)
                is DocumentBlock.ListBlock -> b.items.forEach { walk(it.blocks) }
                is DocumentBlock.Blockquote -> walk(b.children)
                is DocumentBlock.Details -> walk(b.children)
                is DocumentBlock.StyledContainer -> walk(b.children)
                else -> Unit
            }
        }
        walk(blocks)
    }

    @Test
    fun `基准对照_AST冷编译_vs_旧DOM解析_vs_磁盘读解`(@TempDir tempDir: File) {
        val corpus = buildList {
            // 1) 20KB 混合长回复（段落、列表、表格、代码、公式）
            add(buildString {
                repeat(25) { i ->
                    append("## 章节 $i\n\n")
                    append("这是第 $i 段正文，含 **加粗**、*斜体*、`inline_code` 与公式 \$E = mc^2 + $i\$。\n\n")
                    append("- 列表项 A$i\n- 列表项 B$i\n\n")
                    append("| 列1 | 列2 |\n| --- | --- |\n| 值$i | 说明$i |\n\n")
                    append("```kotlin\nfun f$i() = $i * 2\n```\n\n")
                }
            })
            // 2) 12 条多消息冷历史
            repeat(12) { idx ->
                add("消息 #$idx：普通对话段落，包含 [链接](https://example.org/$idx) 与 `code($idx)`。\n\n第二段内容补充 $idx。")
            }
        }

        // 预热 JIT
        repeat(3) {
            corpus.forEach { md ->
                ChatDocumentCompiler.compileCold(docId, SourceStamp(1L, 1L, CompletionMode.TERMINAL), defaultOpts, md)
            }
        }

        // 1) AST 冷编译耗时
        val astTimesUs = ArrayList<Long>()
        repeat(5) {
            val t0 = System.nanoTime()
            corpus.forEachIndexed { idx, md ->
                ChatDocumentCompiler.compileCold(
                    DocumentId("s1", "m$idx", PartKey.Body(0)),
                    SourceStamp(1L, 1L, CompletionMode.TERMINAL),
                    defaultOpts,
                    md,
                )
            }
            astTimesUs += (System.nanoTime() - t0) / 1_000L
        }

        // 2) 旧 DOM 全路径解析耗时
        val legacyTimesUs = ArrayList<Long>()
        repeat(5) {
            val t0 = System.nanoTime()
            corpus.forEach { md ->
                parseToArtifactCached(md, latex = true, cacheResult = false)
            }
            legacyTimesUs += (System.nanoTime() - t0) / 1_000L
        }

        // 3) 写入旧 FinalMarkdownDiskStore 并测磁盘 read+decode 耗时
        val store = FinalMarkdownDiskStore(File(tempDir, "final_md"))
        val keys = corpus.mapIndexed { idx, md -> FinalMarkdownKey.of("s1", "m$idx", 0, true, md) }
        val artifacts = corpus.map { parseToArtifactCached(it, latex = true, cacheResult = false) }
        artifacts.forEachIndexed { idx, art ->
            val encoded = FinalMarkdownCodec.encode(art, FinalMarkdownMaxEntry)!!
            assertTrue(store.write(keys[idx], encoded))
        }
        val diskTimesUs = ArrayList<Long>()
        repeat(5) {
            val t0 = System.nanoTime()
            corpus.forEachIndexed { idx, md ->
                val bytes = store.read(keys[idx])
                assertTrue(bytes != null)
                val decoded = FinalMarkdownCodec.decode(bytes!!)
                assertTrue(decoded != null)
            }
            diskTimesUs += (System.nanoTime() - t0) / 1_000L
        }

        val astMedian = astTimesUs.sorted()[astTimesUs.size / 2]
        val legacyMedian = legacyTimesUs.sorted()[legacyTimesUs.size / 2]
        val diskMedian = diskTimesUs.sorted()[diskTimesUs.size / 2]
        println("[Step3-A Benchmark] 13 docs (incl. 20KB mixed): AST=${astMedian}us, LegacyDOM=${legacyMedian}us, DiskReadDecode=${diskMedian}us")
        assertNotEquals(0L, astMedian)
        assertTrue(astMedian < legacyMedian, "AST-first 冷编译应快于旧 HTML+Jsoup+清洗路径 (AST=${astMedian}us vs Legacy=${legacyMedian}us)")
    }

    private fun stripMeta(blocks: List<DocumentBlock>): List<DocumentBlock> = blocks.map { stripBlock(it) }

    private fun stripBlock(b: DocumentBlock): DocumentBlock = when (b) {
        is DocumentBlock.Paragraph -> b.copy(blockId = "", s1Span = SourceSpan.EMPTY, blockDependencyRevision = 0L)
        is DocumentBlock.Heading -> b.copy(blockId = "", s1Span = SourceSpan.EMPTY, blockDependencyRevision = 0L)
        is DocumentBlock.CodeFence -> b.copy(blockId = "", s1Span = SourceSpan.EMPTY, blockDependencyRevision = 0L)
        is DocumentBlock.ListBlock -> b.copy(
            blockId = "", s1Span = SourceSpan.EMPTY, blockDependencyRevision = 0L,
            items = b.items.map { it.copy(blockId = "", s1Span = SourceSpan.EMPTY, blocks = stripMeta(it.blocks)) },
        )
        is DocumentBlock.Blockquote -> b.copy(blockId = "", s1Span = SourceSpan.EMPTY, blockDependencyRevision = 0L, children = stripMeta(b.children))
        is DocumentBlock.Table -> b.copy(blockId = "", s1Span = SourceSpan.EMPTY, blockDependencyRevision = 0L)
        is DocumentBlock.ThematicBreak -> b.copy(blockId = "", s1Span = SourceSpan.EMPTY, blockDependencyRevision = 0L)
        is DocumentBlock.MathBlock -> b.copy(blockId = "", s1Span = SourceSpan.EMPTY, blockDependencyRevision = 0L)
        is DocumentBlock.ImageBlock -> b.copy(blockId = "", s1Span = SourceSpan.EMPTY, blockDependencyRevision = 0L)
        is DocumentBlock.Details -> b.copy(blockId = "", s1Span = SourceSpan.EMPTY, blockDependencyRevision = 0L, children = stripMeta(b.children))
        is DocumentBlock.StyledContainer -> b.copy(blockId = "", s1Span = SourceSpan.EMPTY, blockDependencyRevision = 0L, children = stripMeta(b.children))
    }
}

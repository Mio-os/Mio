package com.mine.mio.core.contentui.document

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// AST-first 增量编译 v2 单测：
// 1) 流式追加只重算活动尾段（parsedChars < 全文），冻结前缀块保持同一对象引用与 blockId/codeOrdinal；
// 2) 未闭合围栏 / 跨空行未闭合 $$ 块公式 / 未配平 HTML 容器绝不提前冻结；
// 3) 尾段新增链接引用定义自动整篇回算并保留未变前序块身份与依赖版本；
// 4) 任意步进流式编译与全篇冷编译语义逐块对拍一致。
class ChatDocumentIncrementalTest {

    private val id = DocumentId("inc/msg-1/body0")
    private val options = DisplayOptions(markdownEnabled = true, latexEnabled = true, htmlEnabled = true)

    @Test
    fun `streaming append parses only active tail and keeps frozen prefix object identity`() {
        val compiler = ChatDocumentCompiler()
        val p1 = "# Title\n\nFirst paragraph with **bold** and \$a+b\$."
        val p2 = "```kotlin\nval x = 1\n```"
        val p3 = "| A | B |\n| --- | --- |\n| 1 | 2 |"
        val initial = "$p1\n\n$p2\n\n$p3\n\nTail start"

        val doc1 = compiler.compile(id, SourceStamp(1L, 1L, CompletionMode.STREAMING_REPAIR), options, initial)
        assertTrue(compiler.lastCompileStats.fullRecompile)
        assertTrue(compiler.lastCompileStats.frozenBlockCount >= 3, "Expected frozen prefix blocks: ${compiler.lastCompileStats}")

        val appended = "$initial and more words with \$c+d\$"
        val doc2 = compiler.compile(id, SourceStamp(1L, 2L, CompletionMode.STREAMING_REPAIR), options, appended)
        assertFalse(compiler.lastCompileStats.fullRecompile, "Pure append should take incremental tail path")
        assertTrue(
            compiler.lastCompileStats.parsedChars < appended.length / 2,
            "Parsed chars (${compiler.lastCompileStats.parsedChars}) should be much smaller than full (${appended.length})",
        )

        // 前序冻结块严格同对象引用，代码序号和公式索引连续无冲突
        for (i in 0 until 4) {
            assertSame(doc1.blocks[i], doc2.blocks[i], "Frozen block $i should keep identical reference")
        }
        assertEquals(listOf("a+b", "c+d"), doc2.formulas)
        val tailPara = doc2.blocks.last() as DocumentBlock.Paragraph
        val tailMath = tailPara.inlines.filterIsInstance<InlineNode.InlineMath>().single()
        assertEquals("c+d", tailMath.latex)
        assertEquals(1, tailMath.formulaIndex)
    }

    @Test
    fun `unclosed block math spanning blank lines is never prematurely frozen`() {
        val compiler = ChatDocumentCompiler()
        val step1 = "Intro paragraph.\n\n\$\$\na = 1\n\nb = 2"
        val step2 = "$step1\n\$\$\n\nClosing."

        compiler.compile(id, SourceStamp(1L, 1L, CompletionMode.STREAMING_REPAIR), options, step1)
        val doc2 = compiler.compile(id, SourceStamp(1L, 2L, CompletionMode.STREAMING_REPAIR), options, step2)
        val cold = ChatDocumentCompiler.compileCold(id, SourceStamp(1L, 2L, CompletionMode.STREAMING_REPAIR), options, step2)

        assertTrue(doc2.blocks.any { it is DocumentBlock.MathBlock })
        assertEquals(documentSelectionText(cold), documentSelectionText(doc2))
        assertEquals(cold.formulas, doc2.formulas)
    }

    @Test
    fun `unclosed code fence and html details container stay in active tail until closed`() {
        val compiler = ChatDocumentCompiler()
        val s1 = "Lead.\n\n```kotlin\nfun a() {\n\n  println(1)"
        val s2 = "$s1\n}\n```\n\n<details>\n<summary>More</summary>\n\nInner one"
        val s3 = "$s2\n\nInner two\n</details>\n\nAfter."

        compiler.compile(id, SourceStamp(1L, 1L, CompletionMode.STREAMING_REPAIR), options, s1)
        compiler.compile(id, SourceStamp(1L, 2L, CompletionMode.STREAMING_REPAIR), options, s2)
        val doc3 = compiler.compile(id, SourceStamp(1L, 3L, CompletionMode.TERMINAL), options, s3)
        val cold3 = ChatDocumentCompiler.compileCold(id, SourceStamp(1L, 3L, CompletionMode.TERMINAL), options, s3)

        assertEquals(documentSelectionText(cold3), documentSelectionText(doc3))
        assertTrue(doc3.blocks.any { it is DocumentBlock.CodeFence && it.closed })
        assertTrue(doc3.blocks.any { it is DocumentBlock.Details })
    }

    @Test
    fun `trailing link reference definition triggers rollback recompile and resolves earlier link`() {
        val compiler = ChatDocumentCompiler()
        val s1 = "See [guide][doc].\n\n```kotlin\nval kept = true\n```\n\nMiddle."
        val s2 = "$s1\n\n[doc]: https://example.org/guide"

        val doc1 = compiler.compile(id, SourceStamp(1L, 1L, CompletionMode.STREAMING_REPAIR), options, s1)
        val codeBefore = doc1.blocks.filterIsInstance<DocumentBlock.CodeFence>().single()

        val doc2 = compiler.compile(id, SourceStamp(1L, 2L, CompletionMode.STREAMING_REPAIR), options, s2)
        assertTrue(compiler.lastCompileStats.fullRecompile, "New link definition must trigger full rollback recompile")

        val firstPara = doc2.blocks.first() as DocumentBlock.Paragraph
        val link = firstPara.inlines.filterIsInstance<InlineNode.Link>().single()
        assertEquals("https://example.org/guide", link.href)

        // 未变化的前序代码块保住 blockId 与依赖版本，不重复失效
        val codeAfter = doc2.blocks.filterIsInstance<DocumentBlock.CodeFence>().single()
        assertEquals(codeBefore.blockId, codeAfter.blockId)
        assertEquals(codeBefore.blockDependencyRevision, codeAfter.blockDependencyRevision)
    }

    @Test
    fun `streaming to terminal promotion avoids reparse when no half tag is withheld`() {
        val compiler = ChatDocumentCompiler()
        val clean = "Para 1.\n\nPara 2."
        compiler.compile(id, SourceStamp(1L, 1L, CompletionMode.STREAMING_REPAIR), options, clean)
        compiler.compile(id, SourceStamp(1L, 2L, CompletionMode.TERMINAL), options, clean)
        assertEquals(0, compiler.lastCompileStats.parsedChars)

        val halfTag = "Para 1.\n\nLiteral <unclosed"
        val streamingDoc = compiler.compile(id, SourceStamp(1L, 3L, CompletionMode.STREAMING_REPAIR), options, halfTag)
        assertFalse(documentSelectionText(streamingDoc).contains("<unclosed"))
        val terminalDoc = compiler.compile(id, SourceStamp(1L, 4L, CompletionMode.TERMINAL), options, halfTag)
        assertTrue(documentSelectionText(terminalDoc).contains("<unclosed"))
    }

    @Test
    fun `chunked streaming matches cold compile semantics at every step`() {
        val full = """
            # Heading 1

            Intro **bold** *italic* `code` and inline math ${'$'}E = mc^2${'$'}.

            - Item 1
            - Item 2

            ```kotlin
            fun demo() = 42
            ```

            | Col A | Col B |
            | :--- | ---: |
            | left | right |

            > Quoted line with [site][s1].

            <div style="color:red">HTML <b>block</b></div>

            ${'$'}${'$'}
            \frac{a}{b}
            ${'$'}${'$'}

            Final line.

            [s1]: https://example.com
        """.trimIndent()

        val compiler = ChatDocumentCompiler()
        var rev = 0L
        var incrementalHits = 0
        var offset = 7
        while (offset <= full.length) {
            val slice = full.substring(0, offset)
            val mode = if (offset == full.length) CompletionMode.TERMINAL else CompletionMode.STREAMING_REPAIR
            val inc = compiler.compile(id, SourceStamp(1L, ++rev, mode), options, slice)
            if (!compiler.lastCompileStats.fullRecompile && compiler.lastCompileStats.parsedChars > 0) {
                incrementalHits++
            }
            val cold = ChatDocumentCompiler.compileCold(id, SourceStamp(1L, rev, mode), options, slice)
            assertEquals(
                documentSelectionText(cold),
                documentSelectionText(inc),
                "Selection mismatch at offset=$offset",
            )
            assertEquals(cold.formulas, inc.formulas, "Formulas mismatch at offset=$offset")
            assertEquals(
                cold.blocks.map { it::class },
                inc.blocks.map { it::class },
                "Block types mismatch at offset=$offset",
            )
            if (offset == full.length) break
            offset = (offset + 19).coerceAtMost(full.length)
        }
        assertTrue(incrementalHits > 0, "Expected incremental tail parses during multi-block streaming")
    }

    @Test
    fun `ordinary markdown decodes escapes and entities without html re-encoding`() {
        val src = """a < b & "quoted" and \<strong>x\</strong> plus &amp; &#120; &#x1F600;"""
        val doc = ChatDocumentCompiler.compileCold(id, SourceStamp(1L, 1L, CompletionMode.TERMINAL), options, src)
        assertEquals("a < b & \"quoted\" and <strong>x</strong> plus & x 😀", documentSelectionText(doc))
    }

    @Test
    fun `whitespace only blank lines advance frozen prefix during streaming`() {
        val compiler = ChatDocumentCompiler()
        val src = "First paragraph.\n   \nSecond paragraph.\n\t \nActive tail"
        val doc = compiler.compile(id, SourceStamp(1L, 1L, CompletionMode.STREAMING_REPAIR), options, src)
        assertEquals(3, doc.blocks.size)
        assertTrue(
            compiler.lastCompileStats.frozenBlockCount >= 2,
            "Whitespace-only blank lines must freeze earlier completed blocks, got frozen=${compiler.lastCompileStats.frozenBlockCount}",
        )
    }
}

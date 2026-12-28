package com.mine.mio.core.highlight

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

// 行级状态机增量词法引擎回归与性能测试：
// 1) 行内无换行、拼回恒等式；
// 2) 跨行注释/多行串/模板串/HTML script+style（含流式未闭合实时着色）；
// 3) updateLines 前缀零分配引用复用（===）与中间编辑状态收敛 bail-out；
// 4) SSE + JSON 原始抓包语法；
// 5) 50 行流式追加与 2000 行全量高亮延迟预算。
class LineHighlightEngineTest {

    private val hl = CodeHighlighter()

    @Test
    fun roundTripAndNoNewlineInTokensAcrossLanguages() {
        val samples = mapOf(
            "kotlin" to """
                /* block
                   comment */
                val raw = ${'"'}${'"'}${'"'}
                    line1
                    line2
                ${'"'}${'"'}${'"'}
                fun main() = println("hi ${'$'}raw")
            """.trimIndent(),
            "javascript" to """
                const msg = `hello
                ${'$'}{name}!`
                /* multi
                   line */
                console.log(msg)
            """.trimIndent(),
            "xml" to """
                <html lang="en">
                <style>
                  .card { color: #ff0; }
                </style>
                <script>
                  const x = 42
                </script>
                </html>
            """.trimIndent(),
            "rust" to """
                let s = r##"hello
                "world"
                "##;
            """.trimIndent(),
            "python" to """
                doc = '''hello
                world'''
                print(doc)
            """.trimIndent(),
            "markdown" to """
                # Title
                ```kotlin
                val a = 1
                ```
                Done
            """.trimIndent(),
        )

        for ((lang, code) in samples) {
            val res = hl.highlightLines(code, lang)
            assertEquals(code, res.lines.joinToString("\n"), "[$lang] 拼回源码应严格相等")
            for (idx in 0 until res.lineCount) {
                val lineTokens = res.tokensByLine[idx]
                assertTrue(lineTokens.none { '\n' in it.content }, "[$lang] 第 $idx 行 token 不得含换行")
                assertEquals(res.lines[idx], lineTokens.joinToString("") { it.content }, "[$lang] 第 $idx 行拼回恒等")
            }
        }
    }

    @Test
    fun unterminatedMultilineConstructsHighlightImmediatelyDuringStreaming() {
        // 未闭合块注释：每行立即着色 comment，不闪烁
        val comment = hl.highlightLines("/* opening\nstill inside\nthird line", "kotlin")
        assertEquals(3, comment.lineCount)
        assertTrue(comment.tokensByLine[0].all { it is HighlightToken.Styled && it.type == "comment" })
        assertTrue(comment.tokensByLine[1].all { it is HighlightToken.Styled && it.type == "comment" })
        assertTrue(comment.tokensByLine[2].all { it is HighlightToken.Styled && it.type == "comment" })
        assertFalse(comment.endStates[2].isInitial)

        // 未闭合 HTML <script>：JS 子语言在闭合标签到达前即实时着色
        val html = hl.highlightLines("<script>\nconst count = 42", "html")
        assertTrue(html.tokensByLine[0].any { it is HighlightToken.Styled && it.type == "tag" })
        assertTrue(html.tokensByLine[1].any { it is HighlightToken.Styled && it.type == "keyword" && it.content == "const" })
        assertTrue(html.tokensByLine[1].any { it is HighlightToken.Styled && it.type == "number" && it.content == "42" })
        assertFalse(html.endStates[1].isInitial)
    }

    @Test
    fun updateLinesReusesPrefixByReferenceAndBailsOutOnMidEdit() {
        val v1 = hl.updateLines(null, "val a = 1\nval b = 2\nval c = 3", "kotlin")
        val v2 = hl.updateLines(v1, "val a = 1\nval b = 2\nval c = 30\nval d = 4", "kotlin")

        // 前两行完全未变：token 列表引用直接复用（===）
        assertSame(v1.tokensByLine[0], v2.tokensByLine[0])
        assertSame(v1.tokensByLine[1], v2.tokensByLine[1])
        assertNotSame(v1.tokensByLine[2], v2.tokensByLine[2])
        assertEquals(4, v2.lineCount)

        // 完全相同的输入直接返回旧快照引用
        val v2Same = hl.updateLines(v2, "val a = 1\nval b = 2\nval c = 30\nval d = 4", "kotlin")
        assertSame(v2, v2Same)

        // 中间行修改且状态未跨行溢出：后续行 bail-out 复用引用
        val v3 = hl.updateLines(v2, "val a = 1\nval b = 999\nval c = 30\nval d = 4", "kotlin")
        assertSame(v2.tokensByLine[0], v3.tokensByLine[0])
        assertNotSame(v2.tokensByLine[1], v3.tokensByLine[1])
        assertSame(v2.tokensByLine[2], v3.tokensByLine[2])
        assertSame(v2.tokensByLine[3], v3.tokensByLine[3])
    }

    @Test
    fun sseLanguageHighlightsPrefixesCommentsAndJsonPayloads() {
        assertTrue(hl.supports("sse"))

        val comment = hl.highlightLine(": keep-alive", "sse").tokens
        assertEquals(listOf(HighlightToken.Styled(": keep-alive", "comment")), comment)

        val event = hl.highlightLine("event: delta", "sse").tokens
        assertTrue(event.any { it is HighlightToken.Styled && it.type == "keyword" && it.content == "event:" })
        assertTrue(event.any { it is HighlightToken.Styled && it.type == "string" && it.content == "delta" })

        val data = hl.highlightLine("""data: {"ok":true,"empty":null,"n":3.5,"s":"hi"}""", "sse").tokens
        assertTrue(data.any { it is HighlightToken.Styled && it.type == "keyword" && it.content == "data:" })
        assertTrue(data.any { it is HighlightToken.Styled && it.type == "property" && it.content == "\"ok\"" })
        assertTrue(data.any { it is HighlightToken.Styled && it.type == "boolean" && it.content == "true" })
        assertTrue(data.any { it is HighlightToken.Styled && it.type == "keyword" && it.content == "null" })
        assertTrue(data.any { it is HighlightToken.Styled && it.type == "number" && it.content == "3.5" })
        assertTrue(data.any { it is HighlightToken.Styled && it.type == "string" && it.content == "\"hi\"" })

        // 裸 JSON 行直接走 sse 也能准确着色
        val rawJson = hl.highlightLine("""  "enabled": false,""", "sse").tokens
        assertTrue(rawJson.any { it is HighlightToken.Styled && it.type == "property" && it.content == "\"enabled\"" })
        assertTrue(rawJson.any { it is HighlightToken.Styled && it.type == "boolean" && it.content == "false" })
    }

    @Test
    fun incrementalStreamingAndLargeDocumentPerformanceSanity() {
        // 50 行流式按 20 字符分片追加（约 150 帧），增量总耗时应极低
        val lines50 = (1..50).map { i -> """    val item$i: String = computeValue($i, "hello_${'$'}i") // comment $i""" }
        val full50 = lines50.joinToString("\n")
        // 预热 JIT
        hl.highlightLines(full50, "kotlin")

        val startStreamNs = System.nanoTime()
        var prev: HighlightedCodeLines? = null
        var cursor = 20
        while (cursor < full50.length) {
            prev = hl.updateLines(prev, full50.substring(0, cursor), "kotlin")
            cursor += 20
        }
        prev = hl.updateLines(prev, full50, "kotlin")
        val streamMs = (System.nanoTime() - startStreamNs) / 1_000_000.0
        assertEquals(50, prev.lineCount)
        assertTrue(streamMs < 500.0, "50 行 150 帧增量流式高亮耗时过高：${streamMs}ms")

        // 2000 行全量高亮也应快速完成
        val full2000 = (1..2000).joinToString("\n") { i -> """val k$i = calc($i, "v$i") // line $i""" }
        val start2kNs = System.nanoTime()
        val res2k = hl.highlightLines(full2000, "kotlin")
        val ms2k = (System.nanoTime() - start2kNs) / 1_000_000.0
        assertEquals(2000, res2k.lineCount)
        assertTrue(ms2k < 1_500.0, "2000 行全量高亮耗时过高：${ms2k}ms")
    }
}

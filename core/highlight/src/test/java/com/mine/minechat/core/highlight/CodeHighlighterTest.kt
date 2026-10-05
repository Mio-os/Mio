package com.mine.minechat.core.highlight

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `CodeHighlighter` 的对外行为契约：
 * 空/未知语言的退化、别名与大小写容忍、**任意流式前缀都不抛且拼回原文**、以及单例跨线程共享的安全性。
 *
 * 后两组直接支撑消费方的设计：聊天代码块在流式期每个 delta 都拿**半截代码**调这个引擎（围栏一开
 * 就渲染，见 feature/chat 渲染管线），且引擎是文件级 `by lazy` 单例、被主线程与异步解析路径共用。
 */
class CodeHighlighterTest {

    private val highlighter = CodeHighlighter()

    private fun roundTrips(code: String, language: String): Boolean =
        highlighter.highlight(code, language).joinToString(separator = "") { it.content } == code

    // ---- 退化路径 -------------------------------------------------------------------------------

    @Test
    fun `空串返回空列表`() {
        assertEquals(emptyList(), highlighter.highlight("", "python"))
    }

    @Test
    fun `未知语言退化为单个纯文本 token`() {
        val code = "fn main() { println!(\"hi\"); }"
        assertEquals(listOf(HighlightToken.Plain(code)), highlighter.highlight(code, "rust"))
    }

    @Test
    fun `plaintext 退化为单个纯文本 token`() {
        // 消费方（MarkdownBlocks）在围栏没写语言时传的就是这个值，是真实调用路径。
        val code = "just some text"
        assertEquals(listOf(HighlightToken.Plain(code)), highlighter.highlight(code, "plaintext"))
    }

    @Test
    fun `空语言名退化为单个纯文本 token`() {
        assertEquals(listOf(HighlightToken.Plain("x")), highlighter.highlight("x", ""))
    }

    // ---- 语言名解析 -----------------------------------------------------------------------------

    @Test
    fun `支持的内建语言与别名`() {
        // 五个内建语法的全部别名（见各语法文件 aliases）。
        listOf(
            "python", "py", "gyp", "ipython",
            "xml", "html", "xhtml", "rss", "atom", "xjb", "xsd", "xsl", "plist", "wsf", "svg",
            "json", "jsonc", "json5",
            "kotlin", "kt", "kts",
            "javascript", "js", "jsx", "mjs", "cjs",
        ).forEach { assertTrue(highlighter.supports(it), "应支持别名 $it") }
    }

    @Test
    fun `未收录的语言不支持`() {
        // rust / css / graphql 等 25 个语法已按 MineChat 需要裁掉（见 NOTICE.md 行为基线）。
        listOf("rust", "css", "graphql", "handlebars", "java", "swift", "plaintext", "")
            .forEach { assertFalse(highlighter.supports(it), "不应支持 $it") }
    }

    @Test
    fun `语言名大小写与首尾空白被容忍`() {
        listOf("PYTHON", "Python", " python ", "\tPYTHON\n").forEach { name ->
            assertEquals(
                highlighter.highlight(Samples.PYTHON, "python"),
                highlighter.highlight(Samples.PYTHON, name),
                "语言名 $name 应与 python 等价",
            )
        }
    }

    @Test
    fun `重复构造实例不因别名冲突而抛`() {
        // 引擎构造时对别名做唯一性 require；五个语法的别名两两不重叠是本模块的隐含前提。
        repeat(3) { CodeHighlighter() }
    }

    // ---- 流式容错（支撑「全程高亮」：每个 delta 都是一个前缀）----------------------------------------

    @Test
    fun `各语法任意前缀都不抛且能拼回原文`() {
        Samples.ALL.forEach { (language, code) ->
            // 聊天流式期围栏一开就渲染，引擎看到的输入是原文的任意截断。
            for (length in 0..code.length) {
                val prefix = code.take(length)
                assertTrue(
                    roundTrips(prefix, language),
                    "$language 的前 $length 字符前缀：分词必须拼回原文",
                )
            }
        }
    }

    @Test
    fun `截断在词法结构内部也不抛`() {
        // 未闭合的三引号 / 定界符 / 块注释 / 字符串 / 标签 / 模板串——流式期最常见的半截形态。
        listOf(
            "python" to "msg = \"\"\"unterminated",
            "python" to "msg = f\"{name",
            "python" to "def f(x: ",
            "kotlin" to "val x = \"\"\"abc",
            "kotlin" to "/* not closed",
            "javascript" to "const t = `abc ${'$'}{name",
            "javascript" to "const re = /abc",
            "xml" to "<div class=\"box",
            "xml" to "<script>var a = 1;",
            "json" to "{\"a\": \"unterminated",
            "json" to "[1, 2,",
        ).forEach { (language, code) ->
            assertTrue(roundTrips(code, language), "$language 半截输入「$code」：分词必须拼回原文")
        }
    }

    @Test
    fun `空白与换行输入不抛`() {
        listOf("", " ", "\n", "\n\n\n", "\t", " \n \n ").forEach { code ->
            Samples.ALL.forEach { (language, _) ->
                assertTrue(roundTrips(code, language), "$language 对空白输入「$code」必须拼回原文")
            }
        }
    }

    // ---- 并发（引擎是消费方的文件级单例：主线程 + 异步解析路径共用）------------------------------------

    @Test
    fun `冷启动并发首次编译不崩且结果与串行一致`() {
        // 参照：每个语言各自用独立引擎串行跑一遍。
        val serial = Samples.ALL.map { (language, code) ->
            CodeHighlighter().highlight(code, language)
        }

        // 受试：一个全新引擎被多线程同时首次编译五个语法树——这是 compiledRoots 懒编译的真实竞态点。
        val shared = CodeHighlighter()
        val cases = Samples.ALL
        val pool = Executors.newFixedThreadPool(cases.size * 4)
        try {
            val futures = (0 until cases.size * 16).map { i ->
                val (language, code) = cases[i % cases.size]
                pool.submit(Callable { shared.highlight(code, language) })
            }
            futures.forEachIndexed { i, future ->
                assertEquals(serial[i % cases.size], future.get(), "并发结果与串行不一致（第 $i 次）")
            }
        } finally {
            pool.shutdown()
            pool.awaitTermination(30, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `热态并发重复高亮结果稳定`() {
        val (language, code) = "python" to Samples.PYTHON
        val expected = highlighter.highlight(code, language)

        val pool = Executors.newFixedThreadPool(8)
        try {
            val futures = (1..200).map { pool.submit(Callable { highlighter.highlight(code, language) }) }
            futures.forEach { assertEquals(expected, it.get()) }
        } finally {
            pool.shutdown()
            pool.awaitTermination(30, TimeUnit.SECONDS)
        }
    }
}